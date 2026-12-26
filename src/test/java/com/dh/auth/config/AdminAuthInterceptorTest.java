package com.dh.auth.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 관리 API 인가 검사 (auth.api#40).
 *
 * <p>화면(admin.front 미들웨어)에서 버튼을 숨기는 것은 방어선이 아니다. 토큰만 유효하면 통과시키는
 * 구현은 다른 역할의 staff 계정이 API 를 직접 호출해 우회할 수 있다(product.api#25 의 실제 사례).
 */
@ExtendWith(OutputCaptureExtension.class)
class AdminAuthInterceptorTest {

    private final AdminJwtVerifier verifier = mock(AdminJwtVerifier.class);
    private final AdminAuthInterceptor interceptor = new AdminAuthInterceptor(verifier);

    @Test
    @DisplayName("MEMBER_MANAGER 역할이면 회원 API를 통과한다")
    void member_manager는_통과한다() throws Exception {
        givenToken(new AdminPrincipal("admin@posselect.com", Set.of("MEMBER_MANAGER")));

        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean allowed = interceptor.preHandle(request("DELETE", "/api/admin/members/abc"), response, null);

        assertThat(allowed).isTrue();
    }

    @Test
    @DisplayName("SYSTEM_ADMIN 역할이면 회원 API를 통과한다")
    void system_admin도_통과한다() throws Exception {
        givenToken(new AdminPrincipal("root@posselect.com", Set.of("SYSTEM_ADMIN")));

        boolean allowed = interceptor.preHandle(
                request("GET", "/api/admin/members"), new MockHttpServletResponse(), null);

        assertThat(allowed).isTrue();
    }

    @Test
    @DisplayName("다른 관리 역할(ORDER_MANAGER)만 가진 계정은 403으로 거부된다")
    void 역할이_다르면_거부된다() throws Exception {
        givenToken(new AdminPrincipal("order@posselect.com", Set.of("ORDER_MANAGER")));

        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean allowed = interceptor.preHandle(request("DELETE", "/api/admin/members/abc"), response, null);

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("토큰이 없으면 403으로 거부된다")
    void 토큰이_없으면_거부된다() throws Exception {
        when(verifier.verify(null)).thenReturn(null);

        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean allowed = interceptor.preHandle(
                new MockHttpServletRequest("GET", "/api/admin/members"), response, null);

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("GET(목록 조회)도 인가를 요구한다 — 회원 목록 자체가 개인정보다")
    void 조회에도_인가가_필요하다() throws Exception {
        givenToken(new AdminPrincipal("order@posselect.com", Set.of("ORDER_MANAGER")));

        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean allowed = interceptor.preHandle(request("GET", "/api/admin/members"), response, null);

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("등급 정책 API(/api/admin/member-grades)도 MEMBER_MANAGER 는 통과, 다른 역할은 403 (gateway#80)")
    void 등급_정책_API도_역할을_본다() throws Exception {
        givenToken(new AdminPrincipal("member@posselect.com", Set.of("MEMBER_MANAGER")));
        assertThat(interceptor.preHandle(
                request("PUT", "/api/admin/member-grades/SILVER"), new MockHttpServletResponse(), null)).isTrue();

        givenToken(new AdminPrincipal("order@posselect.com", Set.of("ORDER_MANAGER")));
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(request("GET", "/api/admin/member-grades"), response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("1:1 고객 문의 API(/api/admin/inquiries)도 MEMBER_MANAGER/SYSTEM_ADMIN 은 통과, 다른 역할은 403 (gateway#335)")
    void 고객_문의_관리_API도_역할을_본다() throws Exception {
        givenToken(new AdminPrincipal("member@posselect.com", Set.of("MEMBER_MANAGER")));
        assertThat(interceptor.preHandle(
                request("GET", "/api/admin/inquiries"), new MockHttpServletResponse(), null)).isTrue();
        assertThat(interceptor.preHandle(
                request("PATCH", "/api/admin/inquiries/1/answer"), new MockHttpServletResponse(), null)).isTrue();

        givenToken(new AdminPrincipal("order@posselect.com", Set.of("ORDER_MANAGER")));
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(request("GET", "/api/admin/inquiries"), response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("입점·광고 문의 API(/api/admin/business-inquiries)는 PARTNER/SYSTEM_ADMIN 만 통과한다 (gateway#412)")
    void 사업_문의_관리_API도_역할을_본다() throws Exception {
        for (String role : new String[] { "PARTNER", "SYSTEM_ADMIN" }) {
            givenToken(new AdminPrincipal("staff@posselect.com", Set.of(role)));
            assertThat(interceptor.preHandle(request("GET", "/api/admin/business-inquiries"),
                    new MockHttpServletResponse(), null)).isTrue();
        }

        givenToken(new AdminPrincipal("member@posselect.com", Set.of("MEMBER_MANAGER")));
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(
                request("PATCH", "/api/admin/business-inquiries/x/status"), response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("협력사 가입 계정 열기 API(/api/admin/partner-signups)는 PARTNER/SYSTEM_ADMIN 만 통과한다 (gateway#433)")
    void 협력사_가입_계정_API도_역할을_본다() throws Exception {
        String path = "/api/admin/partner-signups/1/account";
        for (String role : new String[] { "PARTNER", "SYSTEM_ADMIN" }) {
            givenToken(new AdminPrincipal("staff@posselect.com", Set.of(role)));
            assertThat(interceptor.preHandle(request("POST", path), new MockHttpServletResponse(), null)).isTrue();
        }

        givenToken(new AdminPrincipal("staff@posselect.com", Set.of("MEMBER_MANAGER", "ORDER_MANAGER", "PRODUCT_MANAGER")));
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(request("POST", path), response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("직원 가입 심사 API(/api/admin/staff-signups)는 SYSTEM_ADMIN 만 통과한다 (gateway#434)")
    void 직원_가입_심사_API는_최고_관리자만() throws Exception {
        String path = "/api/admin/staff-signups/x/approve";
        givenToken(new AdminPrincipal("root@posselect.com", Set.of("SYSTEM_ADMIN")));
        assertThat(interceptor.preHandle(request("POST", path), new MockHttpServletResponse(), null)).isTrue();

        givenToken(new AdminPrincipal("staff@posselect.com",
                Set.of("PARTNER", "MEMBER_MANAGER", "ORDER_MANAGER", "PRODUCT_MANAGER")));
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(request("POST", path), response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("공지사항·FAQ API(/api/admin/notices, /api/admin/faqs)는 MEMBER_MANAGER/SYSTEM_ADMIN 만 통과한다 (gateway#417)")
    void 공지와_FAQ_관리_API도_역할을_본다() throws Exception {
        for (String path : new String[] { "/api/admin/notices", "/api/admin/faqs/x" }) {
            for (String role : new String[] { "MEMBER_MANAGER", "SYSTEM_ADMIN" }) {
                givenToken(new AdminPrincipal("staff@posselect.com", Set.of(role)));
                assertThat(interceptor.preHandle(request("PUT", path), new MockHttpServletResponse(), null)).isTrue();
            }
            givenToken(new AdminPrincipal("partner@posselect.com", Set.of("PARTNER", "PRODUCT_MANAGER")));
            MockHttpServletResponse response = new MockHttpServletResponse();
            assertThat(interceptor.preHandle(request("PUT", path), response, null)).isFalse();
            assertThat(response.getStatus()).isEqualTo(403);
        }
    }

    @Test
    @DisplayName("SYSTEM_ADMIN 역할이면 개별 역할 검사(MEMBER_MANAGER 단독 요구 등)에서 항상 통과한다 (gateway#443)")
    void system_admin은_상위_역할로_통과한다() {
        AdminPrincipal principal = new AdminPrincipal("root@posselect.com", Set.of(AdminPrincipal.SYSTEM_ADMIN));
        assertThat(principal.hasAnyRole("MEMBER_MANAGER")).isTrue();
        assertThat(principal.hasAnyRole("ORDER_MANAGER")).isTrue();
    }

    @Test
    @DisplayName("PATH_ROLES에 등록되지 않은 관리 경로는 통과가 아니라 거부된다 (설정 누락 fail-closed)")
    void 미등록_경로는_거부된다() throws Exception {
        givenToken(new AdminPrincipal("root@posselect.com", Set.of("SYSTEM_ADMIN")));

        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean allowed = interceptor.preHandle(request("GET", "/api/admin/unknown"), response, null);

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("거부 로그에는 이메일이 아니라 sub 가 남는다 (gateway#432)")
    void 거부_로그에_이메일이_없다(CapturedOutput output) throws Exception {
        givenToken(new AdminPrincipal("3f2a1b4c-0000-4000-8000-000000000001", "staff@posselect.com", Set.of("ORDER_MANAGER")));

        interceptor.preHandle(request("GET", "/api/admin/members"), new MockHttpServletResponse(), null);

        assertThat(output.getOut()).contains("역할 부족", "sub=3f2a1b4c-0000-4000-8000-000000000001").doesNotContain("staff@", "posselect.com");
    }

    private void givenToken(AdminPrincipal principal) {
        when(verifier.verify(anyString())).thenReturn(principal);
    }

    private MockHttpServletRequest request(String method, String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.addHeader("Authorization", "Bearer dummy-token");
        return request;
    }
}
