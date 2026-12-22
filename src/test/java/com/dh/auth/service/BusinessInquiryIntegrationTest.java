package com.dh.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.dh.auth.config.AdminJwtVerifier;
import com.dh.auth.config.AdminPrincipal;
import com.dh.auth.config.OrderApiClient;
import com.dh.auth.dto.BusinessInquiryDtos.CreateBusinessInquiryRequest;
import com.dh.auth.entity.BusinessInquiryStatus;
import com.dh.auth.entity.BusinessInquiryType;
import com.dh.auth.security.KeycloakClient;

/** 입점·광고 문의를 HTTP 부터 실제 Postgres(Flyway 스키마)까지 검증한다 (gateway#412). */
@SpringBootTest
@Testcontainers
class BusinessInquiryIntegrationTest {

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
    private BusinessInquiryService service;
    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM business_inquiries");
        jdbc.update("DELETE FROM admin_audit_logs");
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        when(adminJwtVerifier.verify(anyString()))
                .thenReturn(new AdminPrincipal("staff-1", "partner@posselect.com", Set.of("PARTNER")));
    }

    private static String body(UUID requestId, String type, String phone, String email, String website) {
        return """
                {"requestId":"%s","type":"%s","companyName":"테스트상사","contactName":"홍길동",
                 "phone":"%s","email":"%s","content":"첫 줄\\n둘째 줄","website":"%s",
                 "privacyConsent":true}
                """.formatted(requestId, type, phone, email, website);
    }

    private static String validBody(UUID requestId, String type) {
        return body(requestId, type, "02-1234-5678", "hong@example.com", "");
    }

    private Integer rows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM business_inquiries", Integer.class);
    }

    @Test
    @DisplayName("비로그인 접수는 201 과 접수 번호를 주고 저장하며, 입력한 개인정보는 되돌려 주지 않는다")
    void 접수() throws Exception {
        mvc.perform(post("/api/business-inquiries").contentType(MediaType.APPLICATION_JSON)
                        .content(validBody(UUID.randomUUID(), "PARTNERSHIP")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.publicId").exists())
                .andExpect(jsonPath("$.type").value("PARTNERSHIP"))
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.email").doesNotExist());

        assertThat(jdbc.queryForMap("SELECT * FROM business_inquiries"))
                .containsEntry("type", "PARTNERSHIP")
                .containsEntry("company_name", "테스트상사")
                .containsEntry("phone", "02-1234-5678")
                .containsEntry("content", "첫 줄\n둘째 줄")
                .containsEntry("status", "RECEIVED");
        assertThat(jdbc.queryForObject("SELECT public_id FROM business_inquiries", UUID.class).version())
                .isEqualTo(7);
        assertThat(jdbc.queryForObject(
                "SELECT privacy_consented_at = created_at FROM business_inquiries", Boolean.class)).isTrue();
    }

    @Test
    @DisplayName("같은 requestId 로 동시에 여러 번 보내도 한 건만 저장되고 같은 접수 번호를 받는다")
    void 멱등성() throws Exception {
        var request = new CreateBusinessInquiryRequest(UUID.randomUUID(), BusinessInquiryType.ADVERTISING,
                "테스트상사", "홍길동", "010-1234-5678", "hong@example.com", "문의", null, true);
        Callable<UUID> submit = () -> service.create(request).getPublicId();

        Set<UUID> publicIds = new java.util.HashSet<>();
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (var future : pool.invokeAll(List.of(submit, submit, submit, submit))) {
                publicIds.add(future.get());
            }
        }

        assertThat(publicIds).hasSize(1);
        assertThat(rows()).isEqualTo(1);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "잘못된 전화번호,   전화주세요,    hong@example.com, ''",
            "숫자가 모자란 번호, --------1234, hong@example.com, ''",
            "잘못된 이메일,     02-1234-5678, hong,             ''",
            "honeypot 채움,     02-1234-5678, hong@example.com, http://spam.example",
    })
    void 형식이_틀리거나_honeypot_이_채워지면_400_이고_저장하지_않는다(
            String name, String phone, String email, String website) throws Exception {
        mvc.perform(post("/api/business-inquiries").contentType(MediaType.APPLICATION_JSON)
                        .content(body(UUID.randomUUID(), "ADVERTISING", phone, email, website)))
                .andExpect(status().isBadRequest());
        assertThat(rows()).isZero();
    }

    @ParameterizedTest(name = "privacyConsent={0}")
    @ValueSource(strings = {"false", "null", "(없음)"})
    void 개인정보_수집에_동의하지_않으면_400_이고_저장하지_않는다(String consent) throws Exception {
        String valid = validBody(UUID.randomUUID(), "PARTNERSHIP");
        String body = consent.equals("(없음)")
                ? valid.replaceFirst(",\\s*\"privacyConsent\":true", "")
                : valid.replace("\"privacyConsent\":true", "\"privacyConsent\":" + consent);
        assertThat(body).isNotEqualTo(valid);
        mvc.perform(post("/api/business-inquiries").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.privacyConsent").exists());
        assertThat(rows()).isZero();
    }

    @Test
    @DisplayName("길이 초과·NUL 문자·없는 종류는 500 이 아니라 400 이다")
    void 비정상_입력() throws Exception {
        String valid = validBody(UUID.randomUUID(), "ADVERTISING");
        for (String bad : List.of(
                valid.replace("테스트상사", "가".repeat(101)),
                valid.replace("첫 줄", "가".repeat(5001)),
                valid.replace("첫 줄", "\\u0000"),
                valid.replace("ADVERTISING", "UNKNOWN"))) {
            mvc.perform(post("/api/business-inquiries").contentType(MediaType.APPLICATION_JSON).content(bad))
                    .andExpect(status().isBadRequest());
        }
        assertThat(rows()).isZero();
    }

    @Test
    @DisplayName("관리자는 종류·상태로 걸러 보고 상태를 바꾸며, 감사 기록에 개인정보가 남지 않는다")
    void 관리자_조회와_상태_변경() throws Exception {
        for (String type : List.of("PARTNERSHIP", "ADVERTISING")) {
            mvc.perform(post("/api/business-inquiries").contentType(MediaType.APPLICATION_JSON)
                    .content(validBody(UUID.randomUUID(), type))).andExpect(status().isCreated());
        }
        UUID partnership = jdbc.queryForObject(
                "SELECT public_id FROM business_inquiries WHERE type = 'PARTNERSHIP'", UUID.class);
        String statusPath = "/api/admin/business-inquiries/" + partnership + "/status";

        // 같은 상태로 두 번 바꿔도 감사 기록은 한 건이다.
        for (int i = 0; i < 2; i++) {
            mvc.perform(patch(statusPath).header("Authorization", "Bearer t")
                            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"REVIEWING\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("REVIEWING"));
        }
        mvc.perform(get("/api/admin/business-inquiries?type=PARTNERSHIP&status=REVIEWING")
                        .header("Authorization", "Bearer t"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "1"))
                .andExpect(jsonPath("$[0].publicId").value(partnership.toString()))
                .andExpect(jsonPath("$[0].email").value("hong@example.com"));
        mvc.perform(get("/api/admin/business-inquiries").header("Authorization", "Bearer t"))
                .andExpect(header().string("X-Total-Count", "2"));
        mvc.perform(patch("/api/admin/business-inquiries/" + UUID.randomUUID() + "/status")
                        .header("Authorization", "Bearer t")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"COMPLETED\"}"))
                .andExpect(status().isNotFound());

        assertThat(jdbc.queryForList(
                "SELECT summary FROM admin_audit_logs WHERE action = 'BUSINESS_INQUIRY_STATUS_CHANGE'", String.class))
                .containsExactly("status=RECEIVED->REVIEWING");
        assertThat(jdbc.queryForList("SELECT summary FROM admin_audit_logs", String.class))
                .hasSize(3)
                .noneMatch(s -> s.contains("홍길동") || s.contains("hong@") || s.contains("1234-5678"));
    }

    @Test
    @DisplayName("토큰이 없으면 관리 API 는 403 이다")
    void 관리_API_인가() throws Exception {
        mvc.perform(get("/api/admin/business-inquiries")).andExpect(status().isForbidden());
    }

    private void insertInquiry(String company, String status, String completedAt) {
        jdbc.update("""
                INSERT INTO business_inquiries (public_id, request_id, type, company_name, contact_name, phone,
                    email, content, status, completed_at, created_at, updated_at)
                VALUES (gen_random_uuid(), gen_random_uuid(), 'PARTNERSHIP', ?, '홍길동', '02-1234-5678',
                    'hong@example.com', '문의', ?, ?::timestamptz, '2020-01-01T00:00:00Z', '2020-01-01T00:00:00Z')
                """, company, status, completedAt);
    }

    @Test
    @DisplayName("처리 완료 후 1년이 된 문의만 지운다 — 1초라도 모자라거나 완료가 아니면 아무리 오래돼도 남긴다")
    void 보유_기간이_지난_문의_삭제() {
        Instant now = Instant.parse("2028-03-01T00:00:00Z");
        insertInquiry("1년 넘음", "COMPLETED", "2026-12-31T00:00:00Z");
        insertInquiry("정확히 1년", "COMPLETED", "2027-03-01T00:00:00Z");
        insertInquiry("1초 모자람", "COMPLETED", "2027-03-01T00:00:01Z");
        insertInquiry("접수", "RECEIVED", null);
        insertInquiry("검토 중", "REVIEWING", null);
        insertInquiry("다시 연 문의", "REVIEWING", "2020-01-01T00:00:00Z");
        insertInquiry("완료 시각 없음", "COMPLETED", null);

        assertThat(service.purgeExpired(now)).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT company_name FROM business_inquiries ORDER BY id", String.class))
                .containsExactly("1초 모자람", "접수", "검토 중", "다시 연 문의", "완료 시각 없음");
        assertThat(service.purgeExpired(now)).isZero();
    }

    @Test
    @DisplayName("완료하면 완료 시각이 남고, 다시 열면 지워지며, 다시 완료하면 새로 센다")
    void 완료_시각_기록() {
        insertInquiry("문의", "RECEIVED", null);
        UUID publicId = jdbc.queryForObject("SELECT public_id FROM business_inquiries", UUID.class);
        String completedAt = "SELECT completed_at IS NOT NULL AND completed_at = updated_at FROM business_inquiries";

        service.changeStatus(publicId, BusinessInquiryStatus.COMPLETED);
        assertThat(jdbc.queryForObject(completedAt, Boolean.class)).isTrue();
        Instant first = jdbc.queryForObject("SELECT completed_at FROM business_inquiries", Timestamp.class).toInstant();
        // 같은 상태를 다시 골라도 보유 기간이 늘어나지 않는다.
        service.changeStatus(publicId, BusinessInquiryStatus.COMPLETED);
        assertThat(jdbc.queryForObject("SELECT completed_at FROM business_inquiries", Timestamp.class).toInstant())
                .isEqualTo(first);

        service.changeStatus(publicId, BusinessInquiryStatus.REVIEWING);
        assertThat(jdbc.queryForObject("SELECT completed_at IS NULL FROM business_inquiries", Boolean.class)).isTrue();
        service.changeStatus(publicId, BusinessInquiryStatus.COMPLETED);
        assertThat(jdbc.queryForObject("SELECT completed_at FROM business_inquiries", Timestamp.class).toInstant())
                .isAfter(first);
    }
}
