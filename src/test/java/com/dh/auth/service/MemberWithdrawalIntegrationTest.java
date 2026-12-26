package com.dh.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.dh.auth.Application;
import com.dh.auth.config.CustomerJwtVerifier;
import com.dh.auth.config.CustomerPrincipal;
import com.dh.auth.entity.Member;
import com.dh.auth.repository.MemberGradeRepository;
import com.dh.auth.repository.MemberRepository;
import com.dh.auth.security.KeycloakClient;
import com.sun.net.httpserver.HttpServer;

/**
 * 회원 탈퇴(gateway#446)의 실패·재시도를 실제 PostgreSQL 과 실제 HTTP 로 확인한다.
 *
 * <p>product.api 는 같은 포트에서 껐다 켤 수 있는 HTTP 서버로 대신한다. 재시도 스케줄러는 이 컨텍스트에서
 * 끄고, 재시작을 재현하는 테스트가 두 번째 애플리케이션을 띄워 실제 스케줄러로 확인한다.
 */
@SpringBootTest(properties = "member-purge.scheduler.enabled=false")
@Testcontainers
class MemberWithdrawalIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withStartupTimeout(Duration.ofMinutes(3));

    private static final int PRODUCT_API_PORT = freePort();

    @DynamicPropertySource
    static void productApi(DynamicPropertyRegistry registry) {
        registry.add("product-api.base-url", () -> "http://localhost:" + PRODUCT_API_PORT);
    }

    @MockitoBean
    private KeycloakClient keycloakClient;

    @MockitoBean
    private CustomerJwtVerifier customerJwtVerifier;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private MemberWithdrawalService withdrawalService;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private MemberGradeRepository memberGradeRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private final List<String> purgeRequests = new CopyOnWriteArrayList<>();
    private HttpServer productApi;
    private MockMvc mvc;
    private String sub;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        jdbc.update("DELETE FROM member_purge_tasks");
        sub = UUID.randomUUID().toString();
        memberRepository.saveAndFlush(new Member(sub, memberGradeRepository.findByIsDefaultTrue().orElseThrow()));
        when(customerJwtVerifier.verifyRequest(any(), any()))
                .thenReturn(new CustomerPrincipal(sub, "leaver@posselect.com", "탈퇴자"));
        when(keycloakClient.deleteUserById(anyString())).thenReturn(true);
    }

    @AfterEach
    void stopProductApi() {
        if (productApi != null) {
            productApi.stop(0);
        }
    }

    @Test
    @DisplayName("product.api 가 정상이면 탈퇴 응답 전에 상품 쪽까지 파기하고 요청 행도 남기지 않는다")
    void purgesEverythingAtOnce() throws Exception {
        startProductApi(200);

        withdraw().andExpect(status().isOk()).andExpect(header().exists("Set-Cookie"));

        assertThat(purgeRequests).containsExactly("{\"userId\":\"" + sub + "\"}");
        assertThat(taskCount()).isZero();
        assertThat(memberCount()).isZero();
        verify(keycloakClient).deleteUserById(sub);
    }

    @Test
    @DisplayName("product.api 가 멈춘 동안 탈퇴하고 파드가 다시 떠도, 복구되면 스케줄러가 남은 파기를 끝낸다")
    void resumesAfterRestartOnceProductApiRecovers() throws Exception {
        withdraw().andExpect(status().isOk());
        assertThat(memberCount()).isZero();
        assertThat(taskCount()).isOne();
        assertThat(jdbc.queryForObject("SELECT last_error FROM member_purge_tasks", String.class)).isNotBlank();

        // 오류 응답도 실패로 다룬다.
        startProductApi(500);
        makeDue();
        withdrawalService.retryPending();
        assertThat(purgeRequests).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT attempts FROM member_purge_tasks", Integer.class)).isEqualTo(2);

        // 다음 시각이 되기 전에는 다시 부르지 않는다.
        withdrawalService.retryPending();
        assertThat(purgeRequests).hasSize(1);
        productApi.stop(0);

        purgeRequests.clear();
        startProductApi(200);
        makeDue();
        try (ConfigurableApplicationContext restarted = startAnotherInstance()) {
            assertThat(restarted.isRunning()).isTrue();
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (taskCount() > 0 && System.nanoTime() < deadline) {
                Thread.sleep(100);
            }
        }
        assertThat(taskCount()).isZero();
        assertThat(purgeRequests).containsExactly("{\"userId\":\"" + sub + "\"}");
    }

    @Test
    @DisplayName("회원 정보 파기가 실패하면 503 이고 아무것도 지워지지 않으며, 다시 탈퇴할 수 있다")
    void localFailureKeepsTheAccount() throws Exception {
        startProductApi(200);
        jdbc.execute("ALTER TABLE member_addresses RENAME TO member_addresses_broken");
        try {
            withdraw().andExpect(status().isServiceUnavailable()).andExpect(header().doesNotExist("Set-Cookie"));
        } finally {
            jdbc.execute("ALTER TABLE member_addresses_broken RENAME TO member_addresses");
        }
        assertThat(memberCount()).isOne();
        assertThat(taskCount()).isZero();
        assertThat(purgeRequests).isEmpty();
        verify(keycloakClient, never()).deleteUserById(anyString());

        withdraw().andExpect(status().isOk());
        assertThat(memberCount()).isZero();
        verify(keycloakClient).deleteUserById(sub);
    }

    @Test
    @DisplayName("Keycloak 계정 삭제가 실패하면 503 이고, 다시 탈퇴하면 끝난다")
    void keycloakFailureIsRetryable() throws Exception {
        startProductApi(200);
        doThrow(new ResourceAccessException("down")).when(keycloakClient).deleteUserById(sub);
        withdraw().andExpect(status().isServiceUnavailable()).andExpect(header().doesNotExist("Set-Cookie"));

        reset(keycloakClient);
        when(keycloakClient.deleteUserById(sub)).thenReturn(true);
        withdraw().andExpect(status().isOk());
        assertThat(taskCount()).isZero();
    }

    @Test
    @DisplayName("같은 탈퇴 요청이 동시에 두 번 와도 둘 다 성공하고 남는 것이 없다")
    void concurrentRequestsBothSucceed() throws Exception {
        startProductApi(200);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> call = () -> withdraw().andReturn().getResponse().getStatus();
            for (Future<Integer> f : pool.invokeAll(List.of(call, call))) {
                assertThat(f.get()).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(memberCount()).isZero();
        assertThat(taskCount()).isZero();
    }

    private ResultActions withdraw() throws Exception {
        return mvc.perform(delete("/api/auth/me"));
    }

    private void makeDue() {
        jdbc.update("UPDATE member_purge_tasks SET next_attempt_at = now()");
    }

    private int taskCount() {
        return jdbc.queryForObject("SELECT count(*) FROM member_purge_tasks", Integer.class);
    }

    private int memberCount() {
        return jdbc.queryForObject("SELECT count(*) FROM members WHERE keycloak_user_id = ?", Integer.class, sub);
    }

    private void startProductApi(int responseStatus) throws IOException {
        productApi = HttpServer.create(new InetSocketAddress("localhost", PRODUCT_API_PORT), 0);
        productApi.createContext("/internal/member-data/purge", exchange -> {
            purgeRequests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(responseStatus, -1);
            exchange.close();
        });
        productApi.start();
    }

    /** 파드 재시작 재현: 같은 DB 를 보는 새 애플리케이션을 띄운다. 재시도는 실제 스케줄러가 한다. */
    private static ConfigurableApplicationContext startAnotherInstance() {
        return new SpringApplicationBuilder(Application.class)
                .web(WebApplicationType.SERVLET)
                .run("--server.port=0",
                        "--spring.datasource.url=" + postgres.getJdbcUrl(),
                        "--spring.datasource.username=" + postgres.getUsername(),
                        "--spring.datasource.password=" + postgres.getPassword(),
                        "--product-api.base-url=http://localhost:" + PRODUCT_API_PORT,
                        "--member-purge.scheduler.delay=PT0.2S");
    }

    private static int freePort() {
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
