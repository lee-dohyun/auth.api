package com.dh.auth.controller;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;

import com.dh.auth.config.CustomerJwtVerifier;
import com.dh.auth.config.Messages;
import com.dh.auth.security.KeycloakClient;
import com.dh.auth.service.EmailOtpService;
import com.dh.auth.service.EmailVerificationService;
import com.dh.auth.service.MemberWithdrawalService;
import com.dh.auth.service.MemberService;
import com.dh.auth.service.PhoneVerificationService;

import jakarta.servlet.http.Cookie;

/**
 * 소셜 로그인 콜백의 redirect_uri 정규화(auth.api#90)와
 * 실패 시 /auth/error?reason=... 리다이렉트(gateway#398)를 검증한다.
 */
class AuthControllerOAuthCallbackTest {

    private static final String FRONTEND_BASE_URL = "https://customer.posselect.com";
    private static final String CANONICAL_REDIRECT_URI = "https://customer.posselect.com/api/auth/callback";

    private KeycloakClient keycloakClient;
    private MemberService memberService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        keycloakClient = mock(KeycloakClient.class);
        memberService = mock(MemberService.class);
        when(keycloakClient.authorizationCodeGrant(eq("code-1"), anyString()))
                .thenReturn(new KeycloakClient.TokenResponse("access", 300, "refresh", false));
        when(keycloakClient.userInfo("access"))
                .thenReturn(new KeycloakClient.UserInfo("sub-1", "social@example.com", "홍길동", true));
        when(memberService.existsByKeycloakUserId("sub-1")).thenReturn(true);
        when(memberService.isOnboardingRequired("sub-1")).thenReturn(Optional.of(false));

        mvc = buildMvc(FRONTEND_BASE_URL);
    }

    private MockMvc buildMvc(String frontendBaseUrl) {
        return MockMvcBuilders
                .standaloneSetup(new AuthController(
                        keycloakClient,
                        mock(EmailVerificationService.class),
                        mock(EmailOtpService.class),
                        mock(PhoneVerificationService.class),
                        memberService,
                        mock(MemberWithdrawalService.class),
                        mock(CustomerJwtVerifier.class),
                        mock(Messages.class),
                        ".posselect.com",
                        frontendBaseUrl))
                .build();
    }

    @Test
    @DisplayName("frontendBaseUrl이 설정되면 X-Forwarded-Port 누락·서버 포트 8080이어도 정규 redirect_uri를 사용한다")
    void frontendBaseUrl_우선_사용_포트_8080_무시() throws Exception {
        mvc.perform(get("/api/auth/callback")
                        .with(req -> {
                            req.setScheme("http");
                            req.setServerName("auth-api.customer.svc.cluster.local");
                            req.setServerPort(8080);
                            return req;
                        })
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "customer.posselect.com")
                        .param("code", "code-1")
                        .param("state", "state-1")
                        .cookie(new Cookie("oauth_state", "state-1")))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/mypage"));

        verify(keycloakClient).authorizationCodeGrant("code-1", CANONICAL_REDIRECT_URI);
    }

    @Test
    @DisplayName("frontendBaseUrl 끝 슬래시는 제거하고 redirect_uri를 조립한다")
    void frontendBaseUrl_끝_슬래시_제거() throws Exception {
        MockMvc trailingSlashMvc = buildMvc("https://customer.posselect.com/");

        trailingSlashMvc.perform(get("/api/auth/callback")
                        .param("code", "code-1")
                        .param("state", "state-1")
                        .cookie(new Cookie("oauth_state", "state-1")))
                .andExpect(status().isFound());

        verify(keycloakClient).authorizationCodeGrant("code-1", CANONICAL_REDIRECT_URI);
    }

    @Test
    @DisplayName("frontendBaseUrl이 비어 있으면 X-Forwarded 헤더 폴백에서 첫 토큰을 쓰고 서버 포트 8080을 붙이지 않는다")
    void fallback_XForwardedHost_있을때_서버포트_8080_안붙임() throws Exception {
        MockMvc fallbackMvc = buildMvc("");

        fallbackMvc.perform(get("/api/auth/callback")
                        .with(req -> {
                            req.setScheme("http");
                            req.setServerName("10.42.0.12");
                            req.setServerPort(8080);
                            return req;
                        })
                        .header("X-Forwarded-Proto", "https, http")
                        .header("X-Forwarded-Host", "customer.posselect.com, internal.local")
                        .param("code", "code-1")
                        .param("state", "state-1")
                        .cookie(new Cookie("oauth_state", "state-1")))
                .andExpect(status().isFound());

        verify(keycloakClient).authorizationCodeGrant("code-1", CANONICAL_REDIRECT_URI);
    }

    @Test
    @DisplayName("폴백에서 X-Forwarded-Host에 :443이 있거나 X-Forwarded-Port가 443이면 기본 포트를 제거한다")
    void fallback_기본포트_443_80_제거() throws Exception {
        MockMvc fallbackMvc = buildMvc("   ");

        fallbackMvc.perform(get("/api/auth/callback")
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "customer.posselect.com:443")
                        .header("X-Forwarded-Port", "443, 8080")
                        .param("code", "code-1")
                        .param("state", "state-1")
                        .cookie(new Cookie("oauth_state", "state-1")))
                .andExpect(status().isFound());

        verify(keycloakClient).authorizationCodeGrant("code-1", CANONICAL_REDIRECT_URI);
    }

    @Test
    @DisplayName("OAuth error=access_denied 시 302 /auth/error?reason=access_denied로 리다이렉트하고 oauth_state 쿠키를 삭제한다")
    void error_access_denied_리다이렉트() throws Exception {
        mvc.perform(get("/api/auth/callback")
                        .param("error", "access_denied")
                        .cookie(new Cookie("oauth_state", "state-1")))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", FRONTEND_BASE_URL + "/auth/error?reason=access_denied"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("oauth_state=")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

        verify(keycloakClient, never()).authorizationCodeGrant(anyString(), anyString());
    }

    @Test
    @DisplayName("알 수 없는 OAuth error 값은 원문을 노출하지 않고 reason=oauth_error로 정규화한다")
    void error_기타값_정규화_리다이렉트() throws Exception {
        mvc.perform(get("/api/auth/callback")
                        .param("error", "unexpected_error_with_raw_text"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", FRONTEND_BASE_URL + "/auth/error?reason=oauth_error"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

        verify(keycloakClient, never()).authorizationCodeGrant(anyString(), anyString());
    }

    @Test
    @DisplayName("state 불일치 또는 code 누락 시 302 /auth/error?reason=invalid_state로 리다이렉트한다")
    void state_불일치_또는_code_누락_리다이렉트() throws Exception {
        mvc.perform(get("/api/auth/callback")
                        .param("code", "code-1")
                        .param("state", "wrong-state")
                        .cookie(new Cookie("oauth_state", "state-1")))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", FRONTEND_BASE_URL + "/auth/error?reason=invalid_state"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

        mvc.perform(get("/api/auth/callback")
                        .param("state", "state-1")
                        .cookie(new Cookie("oauth_state", "state-1")))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", FRONTEND_BASE_URL + "/auth/error?reason=invalid_state"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

        verify(keycloakClient, never()).authorizationCodeGrant(anyString(), anyString());
    }

    @Test
    @DisplayName("Keycloak 토큰 교환 실패(400/401/네트워크 오류) 시 302 /auth/error?reason=token_exchange_failed로 리다이렉트한다")
    void 토큰_교환_실패_리다이렉트() throws Exception {
        when(keycloakClient.authorizationCodeGrant(eq("bad-code"), anyString()))
                .thenThrow(HttpClientErrorException.create(
                        HttpStatus.BAD_REQUEST,
                        "Bad Request",
                        HttpHeaders.EMPTY,
                        "{\"error\":\"invalid_grant\",\"error_description\":\"Incorrect redirect_uri\"}"
                                .getBytes(StandardCharsets.UTF_8),
                        StandardCharsets.UTF_8));

        mvc.perform(get("/api/auth/callback")
                        .param("code", "bad-code")
                        .param("state", "state-1")
                        .cookie(new Cookie("oauth_state", "state-1")))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", FRONTEND_BASE_URL + "/auth/error?reason=token_exchange_failed"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

        when(keycloakClient.authorizationCodeGrant(eq("net-err-code"), anyString()))
                .thenThrow(new ResourceAccessException("Connection refused"));

        mvc.perform(get("/api/auth/callback")
                        .param("code", "net-err-code")
                        .param("state", "state-1")
                        .cookie(new Cookie("oauth_state", "state-1")))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", FRONTEND_BASE_URL + "/auth/error?reason=token_exchange_failed"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));
    }

    @Test
    @DisplayName("사용자 정보 조회·동기화 실패 시 302 /auth/error?reason=sync_failed로 리다이렉트한다")
    void 사용자_동기화_실패_리다이렉트() throws Exception {
        when(keycloakClient.userInfo("access")).thenThrow(new RuntimeException("DB connection error"));

        mvc.perform(get("/api/auth/callback")
                        .param("code", "code-1")
                        .param("state", "state-1")
                        .cookie(new Cookie("oauth_state", "state-1")))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", FRONTEND_BASE_URL + "/auth/error?reason=sync_failed"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));
    }

    @Test
    @DisplayName("frontendBaseUrl이 비어 있을 때 에러 리다이렉트는 상대 경로 /auth/error?reason=...을 사용한다")
    void frontendBaseUrl_빈값일때_상대경로_에러_리다이렉트() throws Exception {
        MockMvc blankBaseMvc = buildMvc("");

        blankBaseMvc.perform(get("/api/auth/callback")
                        .param("error", "access_denied"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/auth/error?reason=access_denied"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));
    }
}
