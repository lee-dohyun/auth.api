package com.dh.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.dh.auth.controller.AuthController;
import com.dh.auth.controller.EmailOtpController;
import com.dh.auth.entity.SignupPurpose;
import com.dh.auth.repository.MemberRepository;
import com.dh.auth.security.KeycloakClient;

/**
 * 이메일 인증번호 가입(auth.api#110)을 HTTP 진입점부터 실 Postgres 까지 태운다. 오류 횟수 제한은 트랜잭션 롤백에,
 * 전화번호 중복은 DB 유니크에 달려 있어 목으로는 확인되지 않는다. Keycloak 과 메일 서버만 목이다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers
class EmailOtpSignupIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withStartupTimeout(Duration.ofMinutes(3));

    private static final Pattern CODE = Pattern.compile("\\d{6}");

    @Autowired
    private AuthController authController;
    @Autowired
    private EmailOtpController emailOtpController;
    @Autowired
    private EmailOtpService emailOtpService;
    @Autowired
    private MemberRepository memberRepository;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoBean
    private KeycloakClient keycloakClient;
    @MockitoBean
    private JavaMailSenderImpl mailSender;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        jdbc.update("delete from email_verifications");
        mvc = MockMvcBuilders.standaloneSetup(authController, emailOtpController).build();
        when(keycloakClient.findUser(anyString())).thenAnswer(call -> new KeycloakClient.UserInfo(
                UUID.nameUUIDFromBytes(call.getArgument(0, String.class).getBytes()).toString(),
                call.getArgument(0), "홍길동", true));
    }

    private MockHttpServletResponse call(String path, String json) throws Exception {
        MockHttpServletResponse response = mvc.perform(post(path).header("Accept-Language", "ko").contentType(MediaType.APPLICATION_JSON)
                .content(json)).andReturn().getResponse();
        response.setCharacterEncoding("UTF-8");
        return response;
    }

    private MockHttpServletResponse send(String email) throws Exception {
        return call("/api/auth/email/send-otp", "{\"email\":\"" + email + "\"}");
    }

    private MockHttpServletResponse check(String email, String code) throws Exception {
        return call("/api/auth/email/verify-otp", "{\"email\":\"" + email + "\",\"code\":\"" + code + "\"}");
    }

    private MockHttpServletResponse signup(String email, String token, String phone) throws Exception {
        return call("/api/auth/signup", "{\"email\":\"" + email + "\",\"password\":\"long-password-1\",\"name\":\"홍길동\","
                + "\"phoneNumber\":\"" + phone + "\",\"emailVerificationToken\":\"" + token + "\"}");
    }

    private String mailedCode() {
        ArgumentCaptor<SimpleMailMessage> mail = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, timeout(3000).atLeastOnce()).send(mail.capture());
        Matcher matcher = CODE.matcher(mail.getValue().getText());
        assertThat(matcher.find()).isTrue();
        return matcher.group();
    }

    private String wrong(String code) {
        return code.equals("000000") ? "000001" : "000000";
    }

    /** 발송·확인을 마치고 토큰을 받는다. */
    private String verified(String email) throws Exception {
        assertThat(send(email).getStatus()).isEqualTo(200);
        String code = jdbc.queryForObject("select otp_code from email_verifications where email = lower(?)",
                String.class, email);
        MockHttpServletResponse response = check(email, code);
        assertThat(response.getStatus()).isEqualTo(200);
        return response.getContentAsString().replaceAll(".*:\"([^\"]+)\".*", "$1");
    }

    private void rewind(String interval) {
        jdbc.update("update email_verifications set last_sent_at = last_sent_at - cast(? as interval), "
                + "otp_expires_at = otp_expires_at - cast(? as interval), "
                + "send_window_started_at = send_window_started_at - cast(? as interval), "
                + "verified_at = verified_at - cast(? as interval)", interval, interval, interval, interval);
    }

    @Test
    @DisplayName("메일로 받은 번호를 확인하면 문자 인증 없이 가입되고 전화번호가 정규형으로 저장된다")
    void 가입_성공() throws Exception {
        assertThat(send("New.User@example.com").getStatus()).isEqualTo(200);
        MockHttpServletResponse checked = check("new.user@example.com", mailedCode());
        String token = checked.getContentAsString().replaceAll(".*:\"([^\"]+)\".*", "$1");

        assertThat(signup("New.User@example.com", token, "010-5555-1001").getStatus()).isEqualTo(201);
        assertThat(memberRepository.existsByCurrentPhoneNumber("+821055551001")).isTrue();
        verify(keycloakClient, never()).issueVerificationToken(anyString());
    }

    @Test
    @DisplayName("토큰이 없거나 틀리거나 다른 주소의 것이거나 30분이 지났으면 계정을 만들지 않는다")
    void 이메일_인증_없이는_가입_불가() throws Exception {
        String token = verified("owner@example.com");
        verified("other@example.com");

        for (MockHttpServletResponse response : List.of(
                signup("nobody@example.com", token, "+821055551002"),
                signup("other@example.com", token, "+821055551002"),
                signup("owner@example.com", "", "+821055551002"),
                signup("owner@example.com", UUID.randomUUID().toString(), "+821055551002"))) {
            assertThat(response.getStatus()).isEqualTo(400);
            assertThat(response.getContentAsString()).contains("EMAIL_NOT_VERIFIED");
        }
        rewind("31 minutes");
        assertThat(signup("owner@example.com", token, "+821055551002").getStatus()).isEqualTo(400);
        verify(keycloakClient, never()).createUser(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("이미 쓰는 전화번호는 표기가 달라도 409, 번호를 고쳐 같은 토큰으로 다시 내면 가입된다")
    void 전화번호_중복() throws Exception {
        assertThat(signup("a@example.com", verified("a@example.com"), "+821055551003").getStatus()).isEqualTo(201);
        String token = verified("b@example.com");

        MockHttpServletResponse duplicated = signup("b@example.com", token, "010-5555-1003");
        assertThat(duplicated.getStatus()).isEqualTo(409);
        assertThat(duplicated.getContentAsString()).contains("휴대폰 번호");
        verify(keycloakClient, never()).createUser(org.mockito.ArgumentMatchers.eq("b@example.com"), any(), any());
        assertThat(signup("b@example.com", token, "").getStatus()).isEqualTo(400);
        assertThat(signup("b@example.com", token, "+821055551004").getStatus()).isEqualTo(201);
    }

    @Test
    @DisplayName("같은 번호로 동시에 가입하면 하나만 성공하고 나머지는 500 이 아니라 409 이며 Keycloak 계정이 지워진다")
    void 동시_가입() throws Exception {
        String t1 = verified("race1@example.com");
        String t2 = verified("race2@example.com");
        // 두 요청이 모두 중복 확인을 통과한 뒤에 저장하도록 계정 생성 시점에서 만나게 한다
        CyclicBarrier barrier = new CyclicBarrier(2);
        when(keycloakClient.createUser(anyString(), anyString(), anyString())).thenAnswer(call -> {
            barrier.await();
            return false;
        });

        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = pool.invokeAll(List.<Callable<Integer>>of(
                    () -> signup("race1@example.com", t1, "+821055551005").getStatus(),
                    () -> signup("race2@example.com", t2, "+821055551005").getStatus()));
            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(201, 409);
        }
        verify(keycloakClient, times(1)).deleteUser(anyString());
    }

    @Test
    @DisplayName("5번 틀리면 맞는 번호도 거부한다 — 오류 횟수가 롤백되지 않는다")
    void 오류_횟수_제한() throws Exception {
        send("guess@example.com");
        String code = mailedCode();
        for (int i = 0; i < 5; i++) {
            assertThat(check("guess@example.com", wrong(code)).getStatus()).isEqualTo(400);
        }
        MockHttpServletResponse blocked = check("guess@example.com", code);
        assertThat(blocked.getStatus()).isEqualTo(400);
        assertThat(blocked.getContentAsString()).contains("횟수를 초과");
    }

    @Test
    @DisplayName("번호는 10분 뒤 만료되고, 한 번 확인하면 다시 쓸 수 없다")
    void 만료와_재사용() throws Exception {
        send("expire@example.com");
        String code = mailedCode();
        rewind("11 minutes");
        assertThat(check("expire@example.com", code).getContentAsString()).contains("만료");

        send("expire@example.com");
        code = jdbc.queryForObject("select otp_code from email_verifications", String.class);
        assertThat(check("expire@example.com", code).getStatus()).isEqualTo(200);
        assertThat(check("expire@example.com", code).getStatus()).isEqualTo(400);
    }

    @Test
    @DisplayName("재발송은 60초 뒤에, 하루 10번까지만 된다. 하루가 지나면 다시 열린다")
    void 발송_제한() throws Exception {
        assertThat(send("limit@example.com").getStatus()).isEqualTo(200);
        MockHttpServletResponse cooldown = send("LIMIT@example.com");
        assertThat(cooldown.getStatus()).isEqualTo(429);
        assertThat(cooldown.getHeader("Retry-After")).isNotNull();

        for (int i = 2; i <= 10; i++) {
            rewind("61 seconds");
            assertThat(send("limit@example.com").getStatus()).as("%d번째", i).isEqualTo(200);
        }
        rewind("61 seconds");
        assertThat(send("limit@example.com").getStatus()).isEqualTo(429);
        rewind("24 hours");
        assertThat(send("limit@example.com").getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("다른 사람이 같은 주소로 재발송해도 이미 확인한 토큰은 살아 있다")
    void 재발송이_확인을_지우지_않는다() throws Exception {
        String token = verified("keep@example.com");
        rewind("61 seconds");
        assertThat(send("keep@example.com").getStatus()).isEqualTo(200);
        assertThat(emailOtpService.isVerified("keep@example.com", SignupPurpose.CUSTOMER_SIGNUP, token)).isTrue();
    }

    @Test
    @DisplayName("메일 서버가 거절하면 보낸 척하지 않고 503")
    void 발송_실패() throws Exception {
        doThrow(new MailSendException("down")).when(mailSender).send(any(SimpleMailMessage.class));
        assertThat(send("down@example.com").getStatus()).isEqualTo(503);
    }

    @Test
    @DisplayName("메일 서버가 느려도 게이트웨이 제한(3초) 전에 답한다")
    void 느린_발송() throws Exception {
        org.mockito.Mockito.doAnswer(call -> {
            Thread.sleep(5000);
            return null;
        }).when(mailSender).send(any(SimpleMailMessage.class));
        long started = System.nanoTime();
        assertThat(send("slow@example.com").getStatus()).isEqualTo(200);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(2800));
    }

    @Test
    @DisplayName("하루 지난 기록만 파기한다")
    void 파기() throws Exception {
        send("old@example.com");
        rewind("25 hours");
        send("fresh@example.com");
        assertThat(emailOtpService.purgeExpired()).isEqualTo(1);
        assertThat(jdbc.queryForList("select email from email_verifications", String.class))
                .containsExactly("fresh@example.com");
    }
}
