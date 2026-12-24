package com.dh.auth.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.dh.auth.config.CustomerJwtVerifier;
import com.dh.auth.config.CustomerPrincipal;
import com.dh.auth.config.Messages;
import com.dh.auth.service.MemberService;
import com.dh.auth.service.MemberService.OnboardingResult;
import com.dh.auth.service.PhoneVerificationService;

/** /api/auth/onboarding 의 HTTP 계약 고정 (auth.api#42, auth.api#82). */
class OnboardingControllerTest {

    private static final String BEARER = "Bearer valid-jwt";
    private static final String PHONE = "+821012345678";
    private static final String BODY =
            "{\"phoneNumber\":\"" + PHONE + "\",\"agreeTerms\":true,\"agreePrivacy\":true,\"marketingOptIn\":true}";

    private MemberService memberService;
    private PhoneVerificationService phoneVerificationService;
    private CustomerJwtVerifier verifier;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        memberService = mock(MemberService.class);
        phoneVerificationService = mock(PhoneVerificationService.class);
        when(phoneVerificationService.isVerificationRequired()).thenReturn(true);
        verifier = mock(CustomerJwtVerifier.class);
        when(verifier.verifyRequest(BEARER, null))
                .thenReturn(new CustomerPrincipal("sub-1", "u@example.com", "홍길동"));
        Messages messages = mock(Messages.class);
        when(messages.get("onboarding.phoneInUse")).thenReturn("이미 사용 중");
        when(memberService.isOnboardingRequired("sub-1")).thenReturn(Optional.of(true));
        mvc = MockMvcBuilders
                .standaloneSetup(new OnboardingController(memberService, phoneVerificationService, messages, verifier))
                .build();
    }

    @Test
    @DisplayName("조회: 유효한 JWT 없이 위조 X-User-Id 만 보내면 401")
    void 조회_토큰이_없으면_401() throws Exception {
        mvc.perform(get("/api/auth/onboarding")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/onboarding").header("X-User-Id", "sub-1")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("조회: 로컬 회원 행이 없는 sub 는 404")
    void 조회_회원이_없으면_404() throws Exception {
        when(memberService.isOnboardingRequired("sub-1")).thenReturn(Optional.empty());
        mvc.perform(get("/api/auth/onboarding").header("Authorization", BEARER)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("조회: 전화번호가 없는 회원은 required=true")
    void 조회_온보딩_필요() throws Exception {
        when(memberService.isOnboardingRequired("sub-1")).thenReturn(Optional.of(true));
        mvc.perform(get("/api/auth/onboarding").header("Authorization", BEARER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.required").value(true));
    }

    @Test
    @DisplayName("완료: 유효한 JWT 없이 위조 X-User-Id 만 보내면 401")
    void 완료_토큰이_없으면_401() throws Exception {
        mvc.perform(post("/api/auth/onboarding").header("X-User-Id", "sub-1")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("완료: 필수 약관 중 하나라도 동의하지 않으면 400 AGREEMENTS_REQUIRED, 회원은 건드리지 않는다")
    void 완료_필수약관_미동의() throws Exception {
        String body = "{\"phoneNumber\":\"" + PHONE + "\",\"agreeTerms\":true,\"agreePrivacy\":false}";
        mvc.perform(post("/api/auth/onboarding").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("AGREEMENTS_REQUIRED"));
        verify(memberService, never()).completeSocialOnboarding(any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("완료: 최근 인증된 번호가 아니면 400 PHONE_NOT_VERIFIED, 회원은 건드리지 않는다")
    void 완료_전화번호_미인증() throws Exception {
        when(phoneVerificationService.isRecentlyVerified(PHONE)).thenReturn(false);
        mvc.perform(post("/api/auth/onboarding").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("PHONE_NOT_VERIFIED"));
        verify(memberService, never()).completeSocialOnboarding(any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("완료: 정상 처리는 200")
    void 완료_정상() throws Exception {
        when(phoneVerificationService.isRecentlyVerified(PHONE)).thenReturn(true);
        when(memberService.completeSocialOnboarding("sub-1", PHONE, true)).thenReturn(OnboardingResult.COMPLETED);
        mvc.perform(post("/api/auth/onboarding").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk());
        verify(memberService, times(1)).completeSocialOnboarding("sub-1", PHONE, true);
    }

    @Test
    @DisplayName("완료: 이미 마친 회원의 재전송은 인증 이력이 조회되지 않아도 200, 회원은 건드리지 않는다 (#52)")
    void 완료_재전송() throws Exception {
        when(memberService.isOnboardingRequired("sub-1")).thenReturn(Optional.of(false));
        when(phoneVerificationService.isRecentlyVerified(PHONE)).thenReturn(false);
        mvc.perform(post("/api/auth/onboarding").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk());
        verify(memberService, never()).completeSocialOnboarding(any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("완료: 로컬 회원 행이 없는 sub 는 404")
    void 완료_회원이_없으면_404() throws Exception {
        when(memberService.isOnboardingRequired("sub-1")).thenReturn(Optional.empty());
        mvc.perform(post("/api/auth/onboarding").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("완료: 다른 회원이 쓰는 번호면 409 와 안내 문구")
    void 완료_번호_중복() throws Exception {
        when(phoneVerificationService.isRecentlyVerified(PHONE)).thenReturn(true);
        when(memberService.completeSocialOnboarding("sub-1", PHONE, true)).thenReturn(OnboardingResult.PHONE_IN_USE);
        mvc.perform(post("/api/auth/onboarding").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("이미 사용 중"));
    }
}
