package com.dh.auth.controller;

import java.util.Map;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.config.CustomerJwtVerifier;
import com.dh.auth.config.CustomerPrincipal;
import com.dh.auth.config.Messages;
import com.dh.auth.dto.AuthDtos.ErrorResponse;
import com.dh.auth.dto.AuthDtos.OnboardingRequest;
import com.dh.auth.service.MemberService;
import com.dh.auth.service.MemberService.OnboardingResult;
import com.dh.auth.service.PhoneVerificationService;

import jakarta.validation.Valid;

/**
 * 소셜 로그인 회원의 가입 마무리(온보딩) — auth.api#42.
 *
 * <p>일반 가입({@code POST /api/auth/signup})은 필수 약관 동의와 휴대폰 본인 인증을 거쳐야 회원이
 * 만들어지는데, 소셜 로그인 콜백은 IdP 인증만으로 회원 행을 만든다. 그래서 소셜 회원은 전화번호가
 * 비어 있고 약관 동의 절차도 밟지 않은 상태로 남았다. 이 컨트롤러가 그 빠진 절차를 로그인 직후에 받는다.
 *
 * <p>"온보딩이 필요한가"는 별도 플래그 없이 <b>본인 인증 전화번호가 비어 있는가</b>로 판정한다 — 일반 가입은
 * 전화번호 없이는 성립하지 않으므로, 비어 있다는 것 자체가 온보딩을 안 거쳤다는 뜻이다.
 *
 * <p>회원은 JWT 서명 재검증으로 확보한 Keycloak {@code sub} 로만 식별한다(auth.api#82). 로그인 후에만 부르는
 * 경로라 gateway {@code PUBLIC_EXACT_PATHS} 등록 대상이 아니다.
 */
@Validated
@RestController
public class OnboardingController {

    private static final String ACCESS_TOKEN_COOKIE = "ACCESS_TOKEN";

    private final MemberService memberService;
    private final PhoneVerificationService phoneVerificationService;
    private final Messages messages;
    private final CustomerJwtVerifier customerJwtVerifier;

    public OnboardingController(
            MemberService memberService,
            PhoneVerificationService phoneVerificationService,
            Messages messages,
            CustomerJwtVerifier customerJwtVerifier) {
        this.memberService = memberService;
        this.phoneVerificationService = phoneVerificationService;
        this.messages = messages;
        this.customerJwtVerifier = customerJwtVerifier;
    }

    /** 온보딩이 남았는지 조회. 로컬 회원 행이 없는 sub 는 404. */
    @GetMapping("/api/auth/onboarding")
    public ResponseEntity<?> status(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return memberService.isOnboardingRequired(principal.userId())
                .map(required -> ResponseEntity.ok(Map.of("required", required)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * 온보딩 완료 — 필수 약관 동의를 확인하고, 방금 인증한 전화번호를 회원에 연결한다.
     *
     * <p>이미 온보딩을 마친 회원이 다시 호출하면 아무것도 바꾸지 않고 200 을 돌려준다(멱등) — 그 판정은
     * 휴대폰 인증 확인보다 <b>앞</b>에 있어야 한다(auth.api#52).
     * 필수 약관 동의 시각은 저장하지 않는다 — 일반 가입도 저장하지 않으며, 두 경로 모두에 동의 이력을
     * 남기는 것은 스키마가 필요한 별도 작업이다.
     */
    @PostMapping("/api/auth/onboarding")
    public ResponseEntity<?> complete(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @Valid @RequestBody OnboardingRequest request) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String userId = principal.userId();
        if (!Boolean.TRUE.equals(request.agreeTerms()) || !Boolean.TRUE.equals(request.agreePrivacy())) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new ErrorResponse("AGREEMENTS_REQUIRED"));
        }
        // 이미 마친 회원의 재전송(응답이 유실된 뒤의 재시도)은 인증 확인보다 먼저 성공으로 답한다(auth.api#52).
        // 첫 요청이 인증 이력을 회원에 연결했으므로 아래 "최근 인증" 조회에는 더 이상 잡히지 않는다 —
        // 이 순서가 뒤집히면 이미 끝난 가입 마무리에 PHONE_NOT_VERIFIED 가 나간다.
        Optional<Boolean> onboardingRequired = memberService.isOnboardingRequired(userId);
        if (onboardingRequired.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        if (!onboardingRequired.get()) {
            return ResponseEntity.ok().build();
        }
        // signup 과 같은 기계 코드를 쓴다 — 프론트가 "인증 만료 → 인증 단계로 되돌리기"를 같은 분기로 처리한다.
        if (phoneVerificationService.isVerificationRequired()
                && !phoneVerificationService.isRecentlyVerified(request.phoneNumber())) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new ErrorResponse("PHONE_NOT_VERIFIED"));
        }

        OnboardingResult result;
        try {
            result = memberService.completeSocialOnboarding(
                    userId, request.phoneNumber(), Boolean.TRUE.equals(request.marketingOptIn()));
        } catch (DataIntegrityViolationException e) {
            // 같은 번호가 동시에 등록돼 DB 유니크에 걸린 경우만 중복으로 답하고, 나머지는 그대로 던진다.
            if (!MemberService.isPhoneNumberTaken(e)) {
                throw e;
            }
            result = OnboardingResult.PHONE_IN_USE;
        }
        return switch (result) {
            case COMPLETED, ALREADY_COMPLETED -> ResponseEntity.ok().build();
            case MEMBER_NOT_FOUND -> ResponseEntity.notFound().build();
            case PHONE_IN_USE -> ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(new ErrorResponse(messages.get("onboarding.phoneInUse")));
        };
    }
}
