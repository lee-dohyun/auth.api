package com.dh.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.ResourceAccessException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.dh.auth.config.PasswordPolicyExceptionHandler;
import com.dh.auth.config.ProductApiClient;
import com.dh.auth.config.ProductApiClient.SellerApplication;
import com.dh.auth.config.ProductApiClient.SignupSeller;
import com.dh.auth.controller.AdminPartnerSignupController;
import com.dh.auth.controller.AuthController;
import com.dh.auth.controller.EmailOtpController;
import com.dh.auth.controller.InternalPartnerSignupController;
import com.dh.auth.security.KeycloakClient;
import com.dh.auth.security.RealmAccountProvisioner;
import com.dh.auth.security.RealmAccountProvisioner.Account;

/**
 * 협력사 화면 가입(gateway#433)을 HTTP 진입점부터 실 Postgres 까지 태운다. 용도 분리와 1회 사용은 DB 제약과 행 잠금에
 * 달려 있어 목으로는 확인되지 않는다. 메일·product.api·Keycloak 만 목이다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers
class PartnerSignupIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withStartupTimeout(Duration.ofMinutes(3));

    private static final String PARTNER = "/internal/partner-signup";
    private static final String CUSTOMER = "/api/auth/email";
    private static final String PASSWORD = "long-password-1";

    @Autowired
    private InternalPartnerSignupController signupController;
    @Autowired
    private AdminPartnerSignupController adminController;
    @Autowired
    private EmailOtpController customerOtpController;
    @Autowired
    private AuthController authController;
    @Autowired
    private PasswordPolicyExceptionHandler passwordPolicyHandler;
    @Autowired
    private PartnerSignupService service;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoBean
    private ProductApiClient productApiClient;
    @MockitoBean
    private RealmAccountProvisioner partnerAccountProvisioner;
    @MockitoBean
    private KeycloakClient keycloakClient;
    @MockitoBean
    private JavaMailSenderImpl mailSender;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        jdbc.update("delete from email_verifications");
        jdbc.update("delete from partner_signup_applications");
        mvc = MockMvcBuilders.standaloneSetup(signupController, adminController, customerOtpController, authController)
                .setControllerAdvice(passwordPolicyHandler).build();
    }

    private MockHttpServletResponse call(String path, String json) throws Exception {
        MockHttpServletResponse response = mvc.perform(post(path).header("Accept-Language", "ko")
                .contentType(MediaType.APPLICATION_JSON).content(json)).andReturn().getResponse();
        response.setCharacterEncoding("UTF-8");
        return response;
    }

    private MockHttpServletResponse send(String base, String email) throws Exception {
        return call(base + "/send-otp", "{\"email\":\"" + email + "\"}");
    }

    private MockHttpServletResponse check(String base, String email, String code) throws Exception {
        return call(base + "/verify-otp", "{\"email\":\"" + email + "\",\"code\":\"" + code + "\"}");
    }

    private String code(String email, String purpose) {
        return jdbc.queryForObject("select otp_code from email_verifications where email = ? and purpose = ?",
                String.class, email, purpose);
    }

    private String verified(String email) throws Exception {
        assertThat(send(PARTNER, email).getStatus()).isEqualTo(200);
        MockHttpServletResponse response = check(PARTNER, email, code(email, "PARTNER_SIGNUP"));
        assertThat(response.getStatus()).isEqualTo(200);
        return token(response);
    }

    private static String token(MockHttpServletResponse response) throws Exception {
        return response.getContentAsString().replaceAll(".*:\"([^\"]+)\".*", "$1");
    }

    private MockHttpServletResponse apply(String email, String token, String password, String name) throws Exception {
        return call(PARTNER, """
                {"email":"%s","emailVerificationToken":"%s","password":"%s","name":"%s",
                 "businessRegistrationNo":"1234567890","mailOrderSalesNo":" ","representativeName":"홍길동",
                 "address":"서울시 중구 1","phone":"02-1234-5678","privacyConsent":true,
                 "sellerId":1,"status":"ACTIVE"}""".formatted(email, token, password, name));
    }

    private void rewind(String interval) {
        jdbc.update("update email_verifications set last_sent_at = last_sent_at - cast(? as interval), "
                + "otp_expires_at = otp_expires_at - cast(? as interval), "
                + "verified_at = verified_at - cast(? as interval)", interval, interval, interval);
    }

    private UUID applicationId(String email) {
        return jdbc.queryForObject("select public_id from partner_signup_applications where email = ?",
                UUID.class, email);
    }

    @Test
    @DisplayName("인증을 마친 신청은 심사 대기로 전달되고 Keycloak 계정은 만들지 않는다. 비밀번호는 해시로만 남는다")
    void 신청() throws Exception {
        String token = verified("shop@example.com");

        assertThat(apply("Shop@example.com", token, PASSWORD, " 테스트상점 ").getStatus()).isEqualTo(202);

        verify(productApiClient).submitSellerApplication(eq(applicationId("shop@example.com")),
                eq(new SellerApplication("테스트상점", "123-45-67890", null, "홍길동", "서울시 중구 1",
                        "02-1234-5678", "shop@example.com")));
        assertThat(jdbc.queryForObject("select password_hash from partner_signup_applications", String.class))
                .startsWith("210000:").doesNotContain(PASSWORD);
        verifyNoInteractions(partnerAccountProvisioner, keycloakClient);
    }

    @Test
    @DisplayName("고객 가입용 번호·토큰은 협력사 가입에, 협력사용은 고객 가입에 통하지 않는다")
    void 용도_분리() throws Exception {
        String email = "both@example.com";
        assertThat(send(CUSTOMER, email).getStatus()).isEqualTo(200);
        assertThat(send(PARTNER, email).getStatus()).isEqualTo(200);
        jdbc.update("update email_verifications set otp_code = '111111' where purpose = 'CUSTOMER_SIGNUP'");
        jdbc.update("update email_verifications set otp_code = '222222' where purpose = 'PARTNER_SIGNUP'");

        assertThat(check(PARTNER, email, "111111").getStatus()).isEqualTo(400);
        assertThat(check(CUSTOMER, email, "222222").getStatus()).isEqualTo(400);

        String customerToken = token(check(CUSTOMER, email, "111111"));
        String partnerToken = token(check(PARTNER, email, "222222"));
        assertThat(apply(email, customerToken, PASSWORD, "상점").getContentAsString()).contains("EMAIL_NOT_VERIFIED");
        MockHttpServletResponse customerSignup = call("/api/auth/signup", "{\"email\":\"" + email
                + "\",\"password\":\"" + PASSWORD + "\",\"name\":\"홍길동\",\"phoneNumber\":\"+821055551099\","
                + "\"emailVerificationToken\":\"" + partnerToken + "\"}");
        assertThat(customerSignup.getStatus()).isEqualTo(400);
        assertThat(customerSignup.getContentAsString()).contains("EMAIL_NOT_VERIFIED");
        verifyNoInteractions(keycloakClient, productApiClient);
    }

    @Test
    @DisplayName("이메일 확인 없이, 남의 토큰으로, 30분이 지나서, 이미 쓴 토큰으로는 신청할 수 없다")
    void 인증_없이_신청_불가() throws Exception {
        String token = verified("owner@example.com");
        verified("other@example.com");
        assertThat(apply("nobody@example.com", UUID.randomUUID().toString(), PASSWORD, "상점").getStatus()).isEqualTo(400);
        assertThat(apply("other@example.com", token, PASSWORD, "상점").getStatus()).isEqualTo(400);
        rewind("31 minutes");
        assertThat(apply("owner@example.com", token, PASSWORD, "상점").getStatus()).isEqualTo(400);
        verifyNoInteractions(productApiClient);

        String used = verified("used@example.com");
        assertThat(apply("used@example.com", used, PASSWORD, "상점").getStatus()).isEqualTo(202);
        assertThat(apply("used@example.com", used, PASSWORD, "상점").getStatus()).isEqualTo(400);
        verify(productApiClient, times(1)).submitSellerApplication(any(), any());
    }

    @Test
    @DisplayName("번호는 만료되고, 한 번만 쓰고, 5번 틀리면 막히고, 60초 안에 재발송되지 않는다")
    void 번호_제한() throws Exception {
        String email = "limit@example.com";
        send(PARTNER, email);
        assertThat(send(PARTNER, email).getStatus()).isEqualTo(429);
        String code = code(email, "PARTNER_SIGNUP");
        rewind("11 minutes");
        assertThat(check(PARTNER, email, code).getContentAsString()).contains("만료");

        send(PARTNER, email);
        code = code(email, "PARTNER_SIGNUP");
        assertThat(check(PARTNER, email, code).getStatus()).isEqualTo(200);
        assertThat(check(PARTNER, email, code).getStatus()).isEqualTo(400);

        rewind("61 seconds");
        send(PARTNER, email);
        code = code(email, "PARTNER_SIGNUP");
        for (int i = 0; i < 5; i++) {
            check(PARTNER, email, code.equals("000000") ? "000001" : "000000");
        }
        assertThat(check(PARTNER, email, code).getContentAsString()).contains("횟수를 초과");
    }

    @Test
    @DisplayName("비밀번호가 10자 미만이거나 이메일과 같으면 규칙을 알려 주고 저장하지 않는다")
    void 비밀번호_정책() throws Exception {
        String email = "policy@example.com";
        String token = verified(email);
        assertThat(apply(email, token, "short1", "상점").getContentAsString()).contains("MIN_LENGTH");
        assertThat(apply(email, token, "POLICY@example.com", "상점").getContentAsString()).contains("NOT_USERNAME");
        assertThat(jdbc.queryForObject("select count(*) from partner_signup_applications", Integer.class)).isZero();
        assertThat(apply(email, token, PASSWORD, "상점").getStatus()).isEqualTo(202);
    }

    @Test
    @DisplayName("product.api 가 실패하면 503 이고, 같은 토큰으로 다시 내면 같은 신청 번호로 접수된다")
    void 전달_실패_후_재시도() throws Exception {
        String email = "retry@example.com";
        String token = verified(email);
        doThrow(new ResourceAccessException("down")).when(productApiClient).submitSellerApplication(any(), any());
        assertThat(apply(email, token, PASSWORD, "상점").getStatus()).isEqualTo(503);
        doNothing().when(productApiClient).submitSellerApplication(any(), any());
        assertThat(apply(email, token, PASSWORD, "상점").getStatus()).isEqualTo(202);

        ArgumentCaptor<UUID> ids = ArgumentCaptor.forClass(UUID.class);
        verify(productApiClient, times(2)).submitSellerApplication(ids.capture(), any());
        assertThat(ids.getAllValues()).containsOnly(applicationId(email));
    }

    @Test
    @DisplayName("같은 신청이 동시에 와도 500 없이 신청은 한 행이다")
    void 동시_신청() throws Exception {
        String email = "race@example.com";
        String token = verified(email);
        try (var pool = Executors.newFixedThreadPool(4)) {
            Callable<Integer> one = () -> apply(email, token, PASSWORD, "상점").getStatus();
            for (var result : pool.invokeAll(List.of(one, one, one, one))) {
                assertThat(result.get()).isIn(202, 400);
            }
        }
        assertThat(jdbc.queryForObject("select count(*) from partner_signup_applications", Integer.class)).isEqualTo(1);
    }

    private MockHttpServletResponse activate(long sellerId) throws Exception {
        return call("/api/admin/partner-signups/" + sellerId + "/account", "");
    }

    private void sellerIs(long sellerId, String email, String status) {
        when(productApiClient.findSignupSeller(sellerId)).thenReturn(
                Optional.of(new SignupSeller(sellerId, applicationId(email), "상점", status)));
    }

    @Test
    @DisplayName("승인된 판매자만 계정이 생기고, seller_id 는 서버가 정하며, 두 번 불러도 계정은 하나다")
    void 계정_열기() throws Exception {
        String email = "approve@example.com";
        apply(email, verified(email), PASSWORD, "상점");
        when(partnerAccountProvisioner.createAccount(anyString(), anyString(), any(), any())).thenReturn(true);

        for (String status : List.of("SUBMITTED", "IN_REVIEW", "REJECTED")) {
            sellerIs(77, email, status);
            assertThat(activate(77).getStatus()).as(status).isEqualTo(409);
        }
        verify(partnerAccountProvisioner, never()).createAccount(any(), any(), any(), any());

        sellerIs(77, email, "ACTIVE");
        assertThat(activate(77).getStatus()).isEqualTo(201);
        assertThat(activate(77).getStatus()).isEqualTo(200);
        verify(partnerAccountProvisioner, times(1)).createAccount(
                eq(email), eq("상점"), eq(Map.of("seller_id", List.of("77"))), any());
        assertThat(jdbc.queryForObject("select password_hash from partner_signup_applications", String.class)).isNull();
        assertThat(jdbc.queryForObject("select count(*) from admin_audit_logs where action = "
                + "'PARTNER_SIGNUP_ACCOUNT_CREATE' and target_id = '77'", Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("계정이 이미 있는 이메일로 신청해도 응답은 같고, 승인 때에만 담당자에게 409 로 알린다")
    void 이미_있는_계정() throws Exception {
        String email = "exists@example.com";
        assertThat(apply(email, verified(email), PASSWORD, "상점").getStatus()).isEqualTo(202);
        sellerIs(78, email, "ACTIVE");
        when(partnerAccountProvisioner.createAccount(anyString(), anyString(), any(), any())).thenReturn(false);
        when(partnerAccountProvisioner.findByUsername(email))
                .thenReturn(Optional.of(new Account("id", email, Map.of("seller_id", List.of("5")))));
        assertThat(activate(78).getStatus()).isEqualTo(409);

        // 계정은 만들었는데 우리 쪽 기록 전에 끊긴 경우: 같은 판매자의 계정이면 마저 끝낸다
        when(partnerAccountProvisioner.findByUsername(email))
                .thenReturn(Optional.of(new Account("id", email, Map.of("seller_id", List.of("78")))));
        assertThat(activate(78).getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select activated_at is not null from partner_signup_applications",
                Boolean.class)).isTrue();

        // 계정이 열린 뒤 다시 신청해도 응답이 같고 비밀번호를 다시 들고 있지 않는다
        rewind("61 seconds");
        assertThat(apply(email, verified(email), "another-password-2", "상점").getStatus()).isEqualTo(202);
        assertThat(jdbc.queryForObject("select password_hash from partner_signup_applications", String.class)).isNull();
    }

    @Test
    @DisplayName("담당자가 대신 등록한 판매자는 404 라 기존 수동 발급을 쓴다")
    void 대리_등록_판매자() throws Exception {
        when(productApiClient.findSignupSeller(anyLong())).thenReturn(Optional.empty());
        assertThat(activate(5).getStatus()).isEqualTo(404);
    }

    @Test
    @DisplayName("계정이 안 열린 채 90일이 지난 신청만 지운다")
    void 파기() throws Exception {
        for (String email : List.of("old@example.com", "fresh@example.com", "active@example.com")) {
            apply(email, verified(email), PASSWORD, "상점");
        }
        jdbc.update("update partner_signup_applications set submitted_at = now() - interval '91 days' "
                + "where email <> 'fresh@example.com'");
        jdbc.update("update partner_signup_applications set activated_at = now() where email = 'active@example.com'");
        assertThat(service.purgeExpired()).isEqualTo(1);
        assertThat(jdbc.queryForList("select email from partner_signup_applications order by email", String.class))
                .containsExactly("active@example.com", "fresh@example.com");
    }
}
