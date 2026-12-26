package com.dh.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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

import com.dh.auth.config.AdminAuthInterceptor;
import com.dh.auth.config.AdminPrincipal;
import com.dh.auth.config.PasswordPolicyExceptionHandler;
import com.dh.auth.controller.AdminStaffSignupController;
import com.dh.auth.controller.InternalPartnerSignupController;
import com.dh.auth.controller.InternalStaffSignupController;
import com.dh.auth.security.RealmAccountProvisioner;
import com.dh.auth.security.RealmAccountProvisioner.Account;

/** 관리자 화면 직원 가입과 승인 (gateway#434). 상태 변경은 실제 PostgreSQL 로 확인한다. */
@Testcontainers
@SpringBootTest
class StaffSignupIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String STAFF = "/internal/staff-signup";
    private static final String PARTNER = "/internal/partner-signup";
    private static final String ADMIN = "/api/admin/staff-signups";
    private static final String EMAIL = "new-staff@example.com";
    private static final String PASSWORD = "long-password-1";
    private static final String ROLES = "{\"roles\":[\"ORDER_MANAGER\",\"PARTNER\"]}";

    @Autowired
    private InternalStaffSignupController signupController;
    @Autowired
    private InternalPartnerSignupController partnerController;
    @Autowired
    private AdminStaffSignupController adminController;
    @Autowired
    private PasswordPolicyExceptionHandler passwordPolicyHandler;
    @Autowired
    private StaffSignupService service;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoBean
    private RealmAccountProvisioner staffAccountProvisioner;
    @MockitoBean
    private JavaMailSenderImpl mailSender;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        jdbc.update("delete from email_verifications");
        jdbc.update("delete from staff_signup_applications");
        jdbc.update("delete from admin_audit_logs");
        mvc = MockMvcBuilders.standaloneSetup(signupController, partnerController, adminController)
                .setControllerAdvice(passwordPolicyHandler).build();
    }

    private MockHttpServletResponse call(String path, String json) throws Exception {
        MockHttpServletResponse response = mvc.perform(post(path).header("Accept-Language", "ko")
                .requestAttr(AdminAuthInterceptor.PRINCIPAL_ATTRIBUTE,
                        new AdminPrincipal("admin-sub", "root@posselect.com", Set.of("SYSTEM_ADMIN")))
                .contentType(MediaType.APPLICATION_JSON).content(json)).andReturn().getResponse();
        response.setCharacterEncoding("UTF-8");
        return response;
    }

    private String verified(String base, String purpose, String email) throws Exception {
        assertThat(call(base + "/send-otp", "{\"email\":\"" + email + "\"}").getStatus()).isEqualTo(200);
        String code = jdbc.queryForObject("select otp_code from email_verifications where email = ? and purpose = ?",
                String.class, email, purpose);
        MockHttpServletResponse response =
                call(base + "/verify-otp", "{\"email\":\"" + email + "\",\"code\":\"" + code + "\"}");
        assertThat(response.getStatus()).isEqualTo(200);
        return response.getContentAsString().replaceAll(".*:\"([^\"]+)\".*", "$1");
    }

    private MockHttpServletResponse apply(String token, String password, String name) throws Exception {
        return call(STAFF, """
                {"email":"%s","emailVerificationToken":"%s","password":"%s","name":"%s","privacyConsent":true,
                 "roles":["SYSTEM_ADMIN"],"status":"APPROVED"}""".formatted(EMAIL, token, password, name));
    }

    /** 신청까지 마치고 신청 번호를 돌려준다. */
    private String applied() throws Exception {
        jdbc.update("delete from email_verifications");
        assertThat(apply(verified(STAFF, "STAFF_SIGNUP", EMAIL), PASSWORD, "김직원").getStatus()).isEqualTo(202);
        return row().get("public_id").toString();
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("select * from staff_signup_applications");
    }

    private void keycloakCreatesAccountFor(String publicId) {
        when(staffAccountProvisioner.createAccount(any(), any(), any(), any())).thenReturn(true);
        when(staffAccountProvisioner.findByUsername(EMAIL)).thenReturn(Optional.of(
                new Account("kc-1", EMAIL, Map.of("signup_application_id", List.of(publicId)))));
    }

    private List<String> audits() {
        return jdbc.queryForList(
                "select action || ':' || target_id || ':' || coalesce(summary, '') from admin_audit_logs order by id",
                String.class);
    }

    @Test
    @DisplayName("신청은 심사 대기로만 저장되고, 본문의 역할·상태는 버려지며, 계정은 만들지 않는다")
    void 신청() throws Exception {
        String token = verified(STAFF, "STAFF_SIGNUP", EMAIL);
        MockHttpServletResponse response = apply(token, PASSWORD, "김직원");

        assertThat(response.getStatus()).isEqualTo(202);
        assertThat(response.getContentAsString()).isEmpty();
        assertThat(row()).containsEntry("status", "PENDING").containsEntry("granted_roles", null)
                .containsEntry("name", "김직원");
        assertThat((String) row().get("password_hash")).doesNotContain(PASSWORD);
        verifyNoInteractions(staffAccountProvisioner);
        assertThat(apply(token, PASSWORD, "재사용").getStatus()).as("쓴 토큰").isEqualTo(400);
        assertThat(row()).containsEntry("name", "김직원");
    }

    @Test
    @DisplayName("이메일 확인 없이, 또는 협력사용으로 받은 토큰으로는 신청할 수 없다")
    void 인증을_건너뛴_신청은_거부한다() throws Exception {
        assertThat(apply("made-up", PASSWORD, "김직원").getStatus()).isEqualTo(400);
        assertThat(apply(verified(PARTNER, "PARTNER_SIGNUP", EMAIL), PASSWORD, "김직원").getStatus()).isEqualTo(400);

        String token = verified(STAFF, "STAFF_SIGNUP", EMAIL);
        jdbc.update("update email_verifications set verified_at = verified_at - interval '31 minutes'");
        assertThat(apply(token, PASSWORD, "김직원").getStatus()).as("30분이 지난 확인").isEqualTo(400);
        assertThat(jdbc.queryForObject("select count(*) from staff_signup_applications", Integer.class)).isZero();
    }

    @Test
    @DisplayName("비밀번호 정책을 어기면 400 이고 같은 토큰으로 다시 낼 수 있다")
    void 비밀번호_정책() throws Exception {
        String token = verified(STAFF, "STAFF_SIGNUP", EMAIL);
        assertThat(apply(token, "short", "김직원").getStatus()).isEqualTo(400);
        assertThat(apply(token, EMAIL, "김직원").getStatus()).isEqualTo(400);
        assertThat(apply(token, PASSWORD, "김직원").getStatus()).isEqualTo(202);
    }

    @Test
    @DisplayName("승인하면 고른 역할만 주고, 비밀번호 해시를 지우고, 감사 기록을 남긴다. 다시 승인해도 바뀌지 않는다")
    void 승인() throws Exception {
        String id = applied();
        keycloakCreatesAccountFor(id);

        MockHttpServletResponse response = call(ADMIN + "/" + id + "/approve", ROLES);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains("\"accountReady\":true").doesNotContain("assword");
        verify(staffAccountProvisioner).grantRealmRoles("kc-1", List.of("ORDER_MANAGER", "PARTNER"));
        assertThat(row()).containsEntry("status", "APPROVED").containsEntry("password_hash", null);
        assertThat(audits()).containsExactly("STAFF_SIGNUP_APPROVE:" + id + ":roles=ORDER_MANAGER,PARTNER");

        assertThat(call(ADMIN + "/" + id + "/approve", "{\"roles\":[\"MEMBER_MANAGER\"]}").getStatus()).isEqualTo(200);
        assertThat(call(ADMIN + "/" + id + "/reject", "{}").getStatus()).isEqualTo(409);
        verify(staffAccountProvisioner, times(1)).grantRealmRoles(anyString(), any());
        assertThat(row()).containsEntry("granted_roles", "ORDER_MANAGER,PARTNER");
        assertThat(audits()).hasSize(1);
    }

    @Test
    @DisplayName("SYSTEM_ADMIN 이나 없는 역할, 빈 역할로는 승인할 수 없다")
    void 줄_수_없는_역할() throws Exception {
        String id = applied();
        for (String roles : new String[] { "[\"SYSTEM_ADMIN\"]", "[\"ROOT\"]", "[]", "[null]", "null" }) {
            assertThat(call(ADMIN + "/" + id + "/approve", "{\"roles\":" + roles + "}").getStatus())
                    .as(roles).isEqualTo(400);
        }
        assertThat(row()).containsEntry("status", "PENDING");
        verifyNoInteractions(staffAccountProvisioner);
    }

    @Test
    @DisplayName("역할을 주다가 실패하면 503 이고, 다시 승인하면 처음 정한 역할로 이어서 끝낸다")
    void 승인_재시도() throws Exception {
        String id = applied();
        keycloakCreatesAccountFor(id);
        doThrow(new ResourceAccessException("down")).doNothing()
                .when(staffAccountProvisioner).grantRealmRoles(anyString(), any());

        assertThat(call(ADMIN + "/" + id + "/approve", ROLES).getStatus()).isEqualTo(503);
        assertThat(row()).containsEntry("status", "APPROVED").containsEntry("provisioned_at", null);
        assertThat(audits()).isEmpty();

        when(staffAccountProvisioner.createAccount(any(), any(), any(), any())).thenReturn(false);
        assertThat(call(ADMIN + "/" + id + "/approve", "{\"roles\":[\"MEMBER_MANAGER\"]}").getStatus()).isEqualTo(200);
        verify(staffAccountProvisioner, times(2)).grantRealmRoles("kc-1", List.of("ORDER_MANAGER", "PARTNER"));
        assertThat(row().get("provisioned_at")).isNotNull();
        assertThat(audits()).hasSize(1);
    }

    @Test
    @DisplayName("같은 이메일의 기존 직원 계정은 건드리지 않고 409 로 알리며 신청은 심사 대기로 남는다")
    void 기존_계정과_겹침() throws Exception {
        String id = applied();
        when(staffAccountProvisioner.createAccount(any(), any(), any(), any())).thenReturn(false);
        when(staffAccountProvisioner.findByUsername(EMAIL))
                .thenReturn(Optional.of(new Account("existing", EMAIL, Map.of())));

        assertThat(call(ADMIN + "/" + id + "/approve", ROLES).getStatus()).isEqualTo(409);
        verify(staffAccountProvisioner, never()).grantRealmRoles(anyString(), any());
        assertThat(row()).containsEntry("status", "PENDING").containsEntry("granted_roles", null);
        assertThat(call(ADMIN + "/" + id + "/reject", "{}").getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("반려하면 비밀번호 해시를 지우고, 다시 신청하면 심사 대기로 돌아온다")
    void 반려와_재신청() throws Exception {
        String id = applied();
        assertThat(call(ADMIN + "/" + id + "/reject", "{}").getStatus()).isEqualTo(200);
        assertThat(row()).containsEntry("status", "REJECTED").containsEntry("password_hash", null);
        assertThat(audits()).containsExactly("STAFF_SIGNUP_REJECT:" + id + ":");
        assertThat(call(ADMIN + "/" + id + "/approve", ROLES).getStatus()).isEqualTo(409);

        assertThat(applied()).isEqualTo(id);
        assertThat(row()).containsEntry("status", "PENDING");
        verifyNoInteractions(staffAccountProvisioner);
    }

    @Test
    @DisplayName("목록은 상태로 거르고, 조회도 감사 기록에 남으며, 기록에 이메일을 적지 않는다")
    void 목록() throws Exception {
        String id = applied();
        MockHttpServletResponse pending =
                mvc.perform(get(ADMIN).param("status", "PENDING")).andReturn().getResponse();
        assertThat(pending.getContentAsString()).contains(id, EMAIL).doesNotContain("password");
        assertThat(pending.getHeader("X-Total-Count")).isEqualTo("1");
        assertThat(mvc.perform(get(ADMIN).param("status", "REJECTED")).andReturn().getResponse()
                .getContentAsString()).isEqualTo("[]");
        assertThat(jdbc.queryForList("select summary from admin_audit_logs", String.class))
                .hasSize(2).noneMatch(s -> s.contains(EMAIL));
        assertThat(call(ADMIN + "/00000000-0000-0000-0000-000000000000/reject", "{}").getStatus()).isEqualTo(404);
    }

    @Test
    @DisplayName("계정이 만들어지지 않은 채 90일이 지난 신청만 지운다")
    void 보관_기간() throws Exception {
        applied();
        assertThat(service.purgeExpired()).isZero();
        jdbc.update("update staff_signup_applications set submitted_at = now() - interval '91 days', "
                + "provisioned_at = now()");
        assertThat(service.purgeExpired()).isZero();
        jdbc.update("update staff_signup_applications set provisioned_at = null");
        assertThat(service.purgeExpired()).isEqualTo(1);
    }
}
