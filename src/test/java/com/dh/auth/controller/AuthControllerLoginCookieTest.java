package com.dh.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;

import com.dh.auth.config.CustomerJwtVerifier;
import com.dh.auth.config.Messages;
import com.dh.auth.security.KeycloakClient;
import com.dh.auth.security.KeycloakClient.TokenResponse;
import com.dh.auth.service.EmailOtpService;
import com.dh.auth.service.EmailVerificationService;
import com.dh.auth.service.MemberWithdrawalService;
import com.dh.auth.service.MemberService;
import com.dh.auth.service.PhoneVerificationService;

import jakarta.servlet.http.Cookie;

/**
 * 로그인·갱신·로그아웃이 내려주는 쿠키 네 개의 수명과 속성을 확인한다(gateway#445).
 * posselect-shell 이 LOGIN_SESSION·LOGIN_FRESH 를 읽어 갱신 시점을 정한다.
 */
class AuthControllerLoginCookieTest {

    private static final String FOURTEEN_DAYS = "Max-Age=1209600";

    private KeycloakClient keycloakClient;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        keycloakClient = mock(KeycloakClient.class);
        when(keycloakClient.findUser(anyString()))
                .thenReturn(new KeycloakClient.UserInfo("sub-1", "user@example.com", "회원", true));
        when(keycloakClient.userInfo(anyString()))
                .thenReturn(new KeycloakClient.UserInfo("sub-1", "user@example.com", "회원", true));
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(
                keycloakClient,
                mock(EmailVerificationService.class),
                mock(EmailOtpService.class),
                mock(PhoneVerificationService.class),
                mock(MemberService.class),
                mock(MemberWithdrawalService.class),
                mock(CustomerJwtVerifier.class),
                mock(Messages.class),
                "posselect.com",
                "https://customer.posselect.com")).build();
    }

    private MockHttpServletResponse login(boolean rememberMe) throws Exception {
        when(keycloakClient.passwordGrant("user@example.com", "pw", rememberMe))
                .thenReturn(new TokenResponse("access", 300, "refresh", rememberMe));
        return send(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"user@example.com\",\"password\":\"pw\",\"rememberMe\":" + rememberMe + "}"));
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private static String cookie(MockHttpServletResponse response, String name) {
        return response.getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(c -> c.startsWith(name + "="))
                .findFirst().orElseThrow();
    }

    private static void assertTokensHidden(MockHttpServletResponse response) {
        assertThat(cookie(response, "ACCESS_TOKEN")).contains("access", "Max-Age=300", "HttpOnly", "Secure");
        assertThat(cookie(response, "REFRESH_TOKEN")).contains("refresh", "Path=/api/auth;", "HttpOnly", "Secure");
        assertThat(cookie(response, "LOGIN_SESSION")).startsWith("LOGIN_SESSION=1;").doesNotContain("HttpOnly");
        assertThat(cookie(response, "LOGIN_FRESH")).startsWith("LOGIN_FRESH=1;")
                .contains("Max-Age=240").doesNotContain("HttpOnly");
    }

    private static void assertAllCleared(MockHttpServletResponse response) {
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(4).allMatch(c -> c.contains("Max-Age=0"));
        assertThat(cookie(response, "REFRESH_TOKEN")).contains("Path=/api/auth;");
    }

    @Test
    @DisplayName("유지 끔: 갱신용 쿠키는 브라우저를 닫으면 사라진다")
    void 유지_끔() throws Exception {
        MockHttpServletResponse response = login(false);

        assertTokensHidden(response);
        assertThat(cookie(response, "REFRESH_TOKEN")).doesNotContain("Max-Age", "Expires");
        assertThat(cookie(response, "LOGIN_SESSION")).doesNotContain("Max-Age", "Expires");
    }

    @Test
    @DisplayName("유지 켬: 갱신용 쿠키가 14일 동안 남는다")
    void 유지_켬() throws Exception {
        MockHttpServletResponse response = login(true);

        assertTokensHidden(response);
        assertThat(cookie(response, "REFRESH_TOKEN")).contains(FOURTEEN_DAYS);
        assertThat(cookie(response, "LOGIN_SESSION")).contains(FOURTEEN_DAYS);
    }

    @Test
    @DisplayName("소셜 로그인도 유지를 켜고 받은 토큰이면 14일 쿠키를 준다")
    void 소셜_로그인() throws Exception {
        when(keycloakClient.authorizationCodeGrant(anyString(), anyString()))
                .thenReturn(new TokenResponse("access", 300, "refresh", true));

        MockHttpServletResponse response = send(get("/api/auth/callback")
                .param("code", "c").param("state", "s").cookie(new Cookie("oauth_state", "s")));

        assertThat(response.getStatus()).isEqualTo(HttpStatus.FOUND.value());
        assertTokensHidden(response);
        assertThat(cookie(response, "REFRESH_TOKEN")).contains(FOURTEEN_DAYS);
    }

    @Test
    @DisplayName("갱신하면 새 토큰과 함께 14일이 다시 시작된다")
    void 갱신() throws Exception {
        when(keycloakClient.refreshToken("old")).thenReturn(new TokenResponse("access", 300, "refresh", true));

        MockHttpServletResponse response = send(post("/api/auth/refresh").cookie(new Cookie("REFRESH_TOKEN", "old")));

        assertThat(response.getStatus()).isEqualTo(200);
        assertTokensHidden(response);
        assertThat(cookie(response, "REFRESH_TOKEN")).contains(FOURTEEN_DAYS);
    }

    @Test
    @DisplayName("갱신할 쿠키가 없거나 만료됐으면 401 과 함께 로그인 쿠키를 모두 지운다")
    void 갱신_거절() throws Exception {
        when(keycloakClient.refreshToken("expired"))
                .thenThrow(new HttpClientErrorException(HttpStatus.BAD_REQUEST));

        for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
                post("/api/auth/refresh"),
                post("/api/auth/refresh").cookie(new Cookie("REFRESH_TOKEN", "expired"))}) {
            MockHttpServletResponse response = send(request);
            assertThat(response.getStatus()).isEqualTo(401);
            assertAllCleared(response);
        }
    }

    @Test
    @DisplayName("로그아웃은 Keycloak 세션을 끝내고, 그 호출이 실패해도 쿠키는 지운다")
    void 로그아웃() throws Exception {
        assertAllCleared(send(post("/api/auth/logout").cookie(new Cookie("REFRESH_TOKEN", "current"))));
        verify(keycloakClient).logout("current");

        doThrow(new ResourceAccessException("down")).when(keycloakClient).logout("current");
        MockHttpServletResponse response = send(post("/api/auth/logout").cookie(new Cookie("REFRESH_TOKEN", "current")));
        assertThat(response.getStatus()).isEqualTo(200);
        assertAllCleared(response);
    }
}
