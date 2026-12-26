package com.dh.auth.controller;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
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
import com.dh.auth.config.Messages;
import com.dh.auth.config.ValidationExceptionHandler;
import com.dh.auth.entity.Member;
import com.dh.auth.entity.MemberGrade;
import com.dh.auth.security.KeycloakClient;
import com.dh.auth.security.KeycloakClient.AdminUserSummary;
import com.dh.auth.service.EmailOtpService;
import com.dh.auth.service.EmailVerificationService;
import com.dh.auth.service.MemberWithdrawalService;
import com.dh.auth.service.MemberService;
import com.dh.auth.service.PhoneVerificationService;

/** 휴대폰 번호 기반 및 기존 가입일 기반 아이디 찾기 계약 검증 (gateway#463). */
class AuthControllerFindIdTest {

    private KeycloakClient keycloakClient;
    private MemberService memberService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        keycloakClient = mock(KeycloakClient.class);
        memberService = mock(MemberService.class);
        Messages messages = mock(Messages.class);
        when(messages.get("validation.findId.target.required")).thenReturn("휴대폰 번호 또는 가입일을 입력하세요.");
        when(messages.get("validation.phone.invalid")).thenReturn("올바른 휴대폰 번호 형식이 아닙니다.");

        AuthController controller = new AuthController(
                keycloakClient,
                mock(EmailVerificationService.class),
                mock(EmailOtpService.class),
                mock(PhoneVerificationService.class),
                memberService,
                mock(MemberWithdrawalService.class),
                mock(CustomerJwtVerifier.class),
                messages,
                ".posselect.com",
                "https://customer.posselect.com");

        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ValidationExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("국내 형식(010-...) 휴대폰 번호와 이름이 일치하면 마스킹된 이메일을 200 으로 반환한다")
    void 휴대폰_국내형식_일치_200() throws Exception {
        Member member = new Member("sub-1", mock(MemberGrade.class));
        when(memberService.findByPhoneNumber("+821012345678")).thenReturn(Optional.of(member));
        when(keycloakClient.findUserById("sub-1"))
                .thenReturn(Optional.of(new AdminUserSummary("sub-1", "alice@example.com", "홍길동", true, true, 0L)));

        mvc.perform(post("/api/auth/find-id")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"홍길동\",\"phoneNumber\":\"010-1234-5678\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maskedEmail").value("a***@example.com"));
    }

    @Test
    @DisplayName("E.164 형식(+8210...) 휴대폰 번호와 이름이 일치하면 마스킹된 이메일을 200 으로 반환한다")
    void 휴대폰_E164_일치_200() throws Exception {
        Member member = new Member("sub-2", mock(MemberGrade.class));
        when(memberService.findByPhoneNumber("+821055556666")).thenReturn(Optional.of(member));
        when(keycloakClient.findUserById("sub-2"))
                .thenReturn(Optional.of(new AdminUserSummary("sub-2", "bob@example.com", "김철수", true, true, 0L)));

        mvc.perform(post("/api/auth/find-id")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"김철수\",\"phoneNumber\":\"+821055556666\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maskedEmail").value("b***@example.com"));
    }

    @Test
    @DisplayName("휴대폰 번호는 있으나 이름이 불일치하면 404 를 반환한다")
    void 이름_불일치_404() throws Exception {
        Member member = new Member("sub-1", mock(MemberGrade.class));
        when(memberService.findByPhoneNumber("+821012345678")).thenReturn(Optional.of(member));
        when(keycloakClient.findUserById("sub-1"))
                .thenReturn(Optional.of(new AdminUserSummary("sub-1", "alice@example.com", "홍길동", true, true, 0L)));

        mvc.perform(post("/api/auth/find-id")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"다른사람\",\"phoneNumber\":\"010-1234-5678\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("등록되지 않은 휴대폰 번호는 404 를 반환한다")
    void 미등록_휴대폰_404() throws Exception {
        when(memberService.findByPhoneNumber("+821099990000")).thenReturn(Optional.empty());

        mvc.perform(post("/api/auth/find-id")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"홍길동\",\"phoneNumber\":\"010-9999-0000\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("유효하지 않은 휴대폰 번호 형식은 400 을 반환한다")
    void 잘못된_휴대폰_400() throws Exception {
        mvc.perform(post("/api/auth/find-id")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"홍길동\",\"phoneNumber\":\"12345\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
        verifyNoInteractions(memberService, keycloakClient);
    }

    @Test
    @DisplayName("휴대폰 번호와 가입일이 모두 비어 있으면 400 을 반환한다")
    void 둘다_비어있으면_400() throws Exception {
        mvc.perform(post("/api/auth/find-id")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"홍길동\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
        verifyNoInteractions(memberService, keycloakClient);
    }

    @Test
    @DisplayName("기존 가입일 기반 아이디 찾기는 그대로 하위 호환된다")
    void 가입일_하위호환_200() throws Exception {
        when(keycloakClient.findEmailByNameAndJoinDate("홍길동", "2026-01-15"))
                .thenReturn(Optional.of("legacy@example.com"));

        mvc.perform(post("/api/auth/find-id")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"홍길동\",\"joinDate\":\"2026-01-15\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maskedEmail").value("l***@example.com"));
        verifyNoInteractions(memberService);
    }
}
