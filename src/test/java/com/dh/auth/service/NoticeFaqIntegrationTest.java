package com.dh.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.dh.auth.config.AdminJwtVerifier;
import com.dh.auth.config.AdminPrincipal;
import com.dh.auth.config.OrderApiClient;
import com.dh.auth.security.KeycloakClient;

/** 공지사항·FAQ 를 HTTP 부터 실제 Postgres(Flyway 스키마·이관 글)까지 검증한다 (gateway#417). */
@SpringBootTest
@Testcontainers
class NoticeFaqIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withStartupTimeout(Duration.ofMinutes(3));

    @MockitoBean
    private KeycloakClient keycloakClient;
    @MockitoBean
    private OrderApiClient orderApiClient;
    @MockitoBean
    private AdminJwtVerifier adminJwtVerifier;

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        // 이관한 글은 request_id 가 없다. 테스트가 만든 글만 지운다.
        jdbc.update("DELETE FROM notices WHERE request_id IS NOT NULL");
        jdbc.update("DELETE FROM faqs WHERE request_id IS NOT NULL");
        jdbc.update("DELETE FROM admin_audit_logs");
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        when(adminJwtVerifier.verify(anyString()))
                .thenReturn(new AdminPrincipal("staff-1", "member@posselect.com", Set.of("MEMBER_MANAGER")));
    }

    private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request, String body) {
        return request.header("Authorization", "Bearer t").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String notice(UUID requestId, String title, String postedOn, boolean published) {
        return """
                {"requestId":"%s","category":"MAINTENANCE","title":"%s","body":"첫 줄\\n<b>둘째</b> 줄",
                 "postedOn":"%s","published":%s}
                """.formatted(requestId, title, postedOn, published);
    }

    private static String faq(UUID requestId, String question, int sortOrder, boolean published) {
        return """
                {"requestId":"%s","category":"ORDER_PAYMENT","question":"%s","answer":"답변",
                 "sortOrder":%d,"published":%s}
                """.formatted(requestId, question, sortOrder, published);
    }

    private List<String> auditActions() {
        return jdbc.queryForList("SELECT action FROM admin_audit_logs ORDER BY id", String.class);
    }

    @Test
    @DisplayName("이관한 글은 로그인 없이 옛 번호 그대로 조회되고, 빠진 번호와 없는 글은 404 다")
    void 이관한_글_공개_조회() throws Exception {
        mvc.perform(get("/api/notices"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].publicId", contains("10", "9", "7", "6", "4", "2", "1")))
                .andExpect(jsonPath("$[0].postedOn").value("2026-12-22"))
                .andExpect(jsonPath("$[0].body").doesNotExist());
        mvc.perform(get("/api/notices/7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("MAINTENANCE"))
                .andExpect(jsonPath("$.body").value(containsString("진행한 정기 점검이 완료되었습니다.\n\n· 점검 일시")));
        for (String missing : List.of("8", "abc", UUID.randomUUID().toString())) {
            mvc.perform(get("/api/notices/" + missing)).andExpect(status().isNotFound());
        }
        mvc.perform(get("/api/faqs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(5)))
                .andExpect(jsonPath("$[0].question").value("배송은 보통 얼마나 걸리나요?"))
                .andExpect(jsonPath("$[4].category").value("MEMBER"));
    }

    @Test
    @DisplayName("공지: 재전송해도 한 건이고, 비공개는 공개 API 에 안 보이며, 게시·삭제가 바로 반영된다")
    void 공지_관리() throws Exception {
        UUID requestId = UUID.randomUUID();
        for (int i = 0; i < 2; i++) {
            mvc.perform(admin(post("/api/admin/notices"), notice(requestId, "긴급 점검", "2026-12-22", false)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.published").value(false));
        }
        String publicId = jdbc.queryForObject(
                "SELECT public_id FROM notices WHERE request_id = ?", String.class, requestId);
        assertThat(UUID.fromString(publicId).version()).isEqualTo(7);
        mvc.perform(get("/api/notices/" + publicId)).andExpect(status().isNotFound());
        mvc.perform(get("/api/notices")).andExpect(jsonPath("$", hasSize(7)));
        mvc.perform(get("/api/admin/notices").header("Authorization", "Bearer t"))
                .andExpect(jsonPath("$", hasSize(8)))
                .andExpect(jsonPath("$[0].publicId").value(publicId));

        mvc.perform(admin(put("/api/admin/notices/" + publicId), notice(requestId, "점검 연기", "2026-12-23", true)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/notices/" + publicId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("점검 연기"))
                .andExpect(jsonPath("$.body").value("첫 줄\n<b>둘째</b> 줄"))
                .andExpect(jsonPath("$.postedOn").value("2026-12-23"));

        for (int i = 0; i < 2; i++) {
            mvc.perform(delete("/api/admin/notices/" + publicId).header("Authorization", "Bearer t"))
                    .andExpect(status().isNoContent());
        }
        mvc.perform(get("/api/notices/" + publicId)).andExpect(status().isNotFound());
        mvc.perform(admin(put("/api/admin/notices/" + publicId), notice(requestId, "없음", "2026-12-23", true)))
                .andExpect(status().isNotFound());
        assertThat(auditActions()).containsExactly("NOTICE_CREATE", "NOTICE_UPDATE", "NOTICE_DELETE");
    }

    @Test
    @DisplayName("FAQ: 표시 순서대로 나오고, 비공개는 빠지며, 재전송·재삭제가 안전하다")
    void FAQ_관리() throws Exception {
        UUID requestId = UUID.randomUUID();
        for (int i = 0; i < 2; i++) {
            mvc.perform(admin(post("/api/admin/faqs"), faq(requestId, "결제 수단은?", 5, true)))
                    .andExpect(status().isCreated());
        }
        mvc.perform(get("/api/faqs"))
                .andExpect(jsonPath("$", hasSize(6)))
                .andExpect(jsonPath("$[0].question").value("결제 수단은?"));

        String path = "/api/admin/faqs/" + jdbc.queryForObject(
                "SELECT public_id FROM faqs WHERE request_id = ?", UUID.class, requestId);
        mvc.perform(admin(put(path), faq(requestId, "결제 수단은?", 5, false))).andExpect(status().isOk());
        mvc.perform(get("/api/faqs")).andExpect(jsonPath("$", hasSize(5)));
        for (int i = 0; i < 2; i++) {
            mvc.perform(delete(path).header("Authorization", "Bearer t")).andExpect(status().isNoContent());
        }
        assertThat(auditActions()).containsExactly("FAQ_CREATE", "FAQ_UPDATE", "FAQ_DELETE");
    }

    @Test
    @DisplayName("잘못된 입력은 400 이고 저장하지 않으며, 토큰이 없으면 403 이다")
    void 입력_검증과_인가() throws Exception {
        String valid = notice(UUID.randomUUID(), "제목", "2026-12-22", true);
        for (String bad : List.of(
                valid.replace("\"제목\"", "\" \""),
                valid.replace("제목", "가".repeat(201)),
                valid.replace("제목", "두\\n줄"),
                valid.replace("첫 줄", "\\u0000"),
                valid.replace("MAINTENANCE", "UNKNOWN"),
                valid.replace("2026-12-22", "2026-13-40"),
                valid.replaceFirst("\"requestId\":\"[^\"]+\",", ""))) {
            assertThat(bad).isNotEqualTo(valid);
            mvc.perform(admin(post("/api/admin/notices"), bad)).andExpect(status().isBadRequest());
        }
        mvc.perform(admin(post("/api/admin/faqs"), faq(UUID.randomUUID(), "질문", -1, true)))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notices", Integer.class)).isEqualTo(6);
        assertThat(auditActions()).isEmpty();

        mvc.perform(get("/api/admin/notices")).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/faqs").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
    }
}
