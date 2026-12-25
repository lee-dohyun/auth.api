package com.dh.auth.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import com.dh.auth.config.CustomerJwtVerifier;
import com.dh.auth.config.CustomerPrincipal;
import com.dh.auth.config.Messages;
import com.dh.auth.config.ValidationExceptionHandler;
import com.dh.auth.dto.AuthDtos.MeResponse;
import com.dh.auth.entity.Member;
import com.dh.auth.entity.MemberGrade;
import com.dh.auth.security.KeycloakClient;
import com.dh.auth.service.EmailOtpService;
import com.dh.auth.service.EmailVerificationService;
import com.dh.auth.service.MemberAddressService;
import com.dh.auth.service.MemberPurgeService;
import com.dh.auth.service.MemberService;
import com.dh.auth.service.PhoneVerificationService;

import jakarta.servlet.http.Cookie;

/**
 * AuthController(/api/auth/me) 및 MemberAddressController(/api/auth/addresses/**) 가
 * 위조 X-User-Email/X-User-Id 헤더 단독 호출을 거부하고, 검증된 JWT sub 만 신뢰함을 고정한다 (auth.api#82).
 */
class AuthAndAddressJwtSecurityTest {

    private static final String BEARER = "Bearer valid-customer-jwt";
    private static final CustomerPrincipal PRINCIPAL =
            new CustomerPrincipal("sub-real-1", "real@posselect.com", "홍길동");

    private KeycloakClient keycloakClient;
    private MemberService memberService;
    private MemberPurgeService memberPurgeService;
    private MemberAddressService memberAddressService;
    private Messages messages;
    private CustomerJwtVerifier verifier;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        keycloakClient = mock(KeycloakClient.class);
        memberService = mock(MemberService.class);
        memberPurgeService = mock(MemberPurgeService.class);
        memberAddressService = mock(MemberAddressService.class);
        messages = mock(Messages.class);
        when(messages.get("profile.emailInUse")).thenReturn("이미 사용 중인 이메일입니다.");
        verifier = mock(CustomerJwtVerifier.class);
        when(verifier.verifyRequest(BEARER, null)).thenReturn(PRINCIPAL);
        when(verifier.verifyRequest(null, "cookie-jwt")).thenReturn(PRINCIPAL);

        AuthController authController = new AuthController(
                keycloakClient,
                mock(EmailVerificationService.class),
                mock(EmailOtpService.class),
                mock(PhoneVerificationService.class),
                memberService,
                memberPurgeService,
                verifier,
                messages,
                ".posselect.com",
                "https://customer.posselect.com");
        MemberAddressController addressController = new MemberAddressController(memberAddressService, verifier);

        mvc = MockMvcBuilders.standaloneSetup(authController, addressController)
                .setControllerAdvice(new ValidationExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("위조 X-User-Email/X-User-Id 헤더만 실은 요청은 회원·배송지 전 경로에서 401 거부")
    void 위조_헤더_단독_호출은_전부_401() throws Exception {
        String updateBody = "{\"email\":\"attacker@evil.com\",\"name\":\"해커\"}";
        String addrBody = "{\"label\":\"집\",\"recipientName\":\"홍길동\",\"phoneNumber\":\"01012345678\","
                + "\"zipCode\":\"06000\",\"address1\":\"서울시\",\"address2\":\"101호\",\"isDefault\":true}";

        mvc.perform(get("/api/auth/me")
                        .header("X-User-Email", "victim@posselect.com")
                        .header("X-User-Id", "victim-sub"))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/auth/me")
                        .header("X-User-Email", "victim@posselect.com")
                        .contentType(MediaType.APPLICATION_JSON).content(updateBody))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/auth/me")
                        .header("X-User-Email", "victim@posselect.com"))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/auth/me/marketing")
                        .header("X-User-Id", "victim-sub")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"marketingOptIn\":true}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/addresses")
                        .header("X-User-Email", "victim@posselect.com"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/addresses")
                        .header("X-User-Email", "victim@posselect.com")
                        .contentType(MediaType.APPLICATION_JSON).content(addrBody))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/auth/addresses/1")
                        .header("X-User-Email", "victim@posselect.com")
                        .contentType(MediaType.APPLICATION_JSON).content(addrBody))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/auth/addresses/1")
                        .header("X-User-Email", "victim@posselect.com"))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/auth/addresses/1/default")
                        .header("X-User-Email", "victim@posselect.com"))
                .andExpect(status().isUnauthorized());

        verify(keycloakClient, never()).updateUserById(any(), any(), any(), any(), any(), any());
        verify(memberPurgeService, never()).purgeLocalData(any());
        verify(memberAddressService, never()).list(any());
    }

    @Test
    @DisplayName("유효한 JWT 로 /api/auth/me 조회·수정·탈퇴 시 불변 sub 로 처리한다")
    void 유효한_JWT_회원_API_sub_처리() throws Exception {
        mvc.perform(get("/api/auth/me").header("Authorization", BEARER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("real@posselect.com"))
                .andExpect(jsonPath("$.name").value("홍길동"));

        when(keycloakClient.updateUserById("sub-real-1", "real@posselect.com", "홍길동",
                "new@posselect.com", "임꺽정", null))
                .thenReturn(new MeResponse("new@posselect.com", "임꺽정"));
        mvc.perform(put("/api/auth/me").cookie(new Cookie("ACCESS_TOKEN", "cookie-jwt"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new@posselect.com\",\"name\":\"임꺽정\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("new@posselect.com"));

        mvc.perform(delete("/api/auth/me").header("Authorization", BEARER))
                .andExpect(status().isOk());
        verify(memberPurgeService).purgeLocalData("sub-real-1");
        verify(keycloakClient).deleteUserById("sub-real-1");
    }

    @Test
    @DisplayName("유효한 JWT 로 배송지 조회·삭제 시 불변 sub 를 서비스에 전달한다")
    void 유효한_JWT_배송지_sub_전달() throws Exception {
        when(memberAddressService.list("sub-real-1")).thenReturn(List.of());
        mvc.perform(get("/api/auth/addresses").header("Authorization", BEARER))
                .andExpect(status().isOk());
        verify(memberAddressService).list(eq("sub-real-1"));

        mvc.perform(delete("/api/auth/addresses/42").header("Authorization", BEARER))
                .andExpect(status().isNoContent());
        verify(memberAddressService).delete("sub-real-1", 42L);
    }

    @Test
    @DisplayName("GET /api/auth/me 는 로컬 Member 가 있으면 phoneNumber·marketingOptIn 을 함께 반환한다")
    void 내정보_조회_로컬_필드_포함() throws Exception {
        Member member = new Member("sub-real-1", mock(MemberGrade.class));
        member.changePhoneNumber("+821012345678");
        member.changeMarketingOptIn(true);
        when(memberService.findByKeycloakUserId("sub-real-1")).thenReturn(Optional.of(member));

        mvc.perform(get("/api/auth/me").header("Authorization", BEARER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("real@posselect.com"))
                .andExpect(jsonPath("$.name").value("홍길동"))
                .andExpect(jsonPath("$.phoneNumber").value("+821012345678"))
                .andExpect(jsonPath("$.marketingOptIn").value(true));
    }

    @Test
    @DisplayName("PUT /api/auth/me 는 형식·길이 위반 시 400, Keycloak 409 충돌 시 409 한국어 메시지를 반환한다")
    void 프로필_수정_검증과_409_매핑() throws Exception {
        mvc.perform(put("/api/auth/me").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"not-an-email\",\"name\":\"홍길동\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.email").exists());

        String tooLongName = "가".repeat(101);
        mvc.perform(put("/api/auth/me").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + tooLongName + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.name").exists());

        when(keycloakClient.updateUserById("sub-real-1", "real@posselect.com", "홍길동",
                "dup@posselect.com", null, null))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "이미 사용 중인 이메일입니다."));
        mvc.perform(put("/api/auth/me").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"dup@posselect.com\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("이미 사용 중인 이메일입니다."));
    }

    @Test
    @DisplayName("PUT /api/auth/me/marketing 은 동의 변경을 저장하고 누락 시 400, 회원 부재 시 404 를 반환한다")
    void 마케팅_수신동의_변경() throws Exception {
        Member member = new Member("sub-real-1", mock(MemberGrade.class));
        member.changePhoneNumber("+821012345678");
        member.changeMarketingOptIn(false);
        when(memberService.updateMarketingOptIn("sub-real-1", false)).thenReturn(Optional.of(member));

        mvc.perform(put("/api/auth/me/marketing").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"marketingOptIn\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.marketingOptIn").value(false))
                .andExpect(jsonPath("$.phoneNumber").value("+821012345678"));

        mvc.perform(put("/api/auth/me/marketing").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.marketingOptIn").exists());

        when(memberService.updateMarketingOptIn("sub-real-1", true)).thenReturn(Optional.empty());
        mvc.perform(put("/api/auth/me/marketing").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"marketingOptIn\":true}"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("배송지 생성·수정 시 컬럼 한도를 초과하면 400 Bad Request 를 반환한다")
    void 배송지_컬럼_한도_검증_400() throws Exception {
        String overLabel = "가".repeat(31);
        String overBody = "{\"label\":\"" + overLabel + "\",\"recipientName\":\"홍길동\","
                + "\"phoneNumber\":\"01012345678\",\"zipCode\":\"06000\",\"address1\":\"서울시\"}";

        mvc.perform(post("/api/auth/addresses").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON).content(overBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.label").exists());

        String overZipBody = "{\"label\":\"집\",\"recipientName\":\"홍길동\","
                + "\"phoneNumber\":\"01012345678\",\"zipCode\":\"12345678901\",\"address1\":\"서울시\"}";
        mvc.perform(put("/api/auth/addresses/1").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON).content(overZipBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.zipCode").exists());
    }
}
