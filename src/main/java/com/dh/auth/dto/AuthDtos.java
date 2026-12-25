package com.dh.auth.dto;

import com.dh.auth.support.ValidPhoneNumber;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class AuthDtos {

    // 메시지는 messages*.properties에서 요청 로케일(ko/en/zh/ja)에 맞춰 해석된다 — LocaleConfig 참고.
    // 전화번호는 국가별 정규식 대신 @ValidPhoneNumber(libphonenumber)로 검증한다 — PhoneNumbers 참고.

    public record SignupRequest(
            @NotBlank(message = "{validation.email.required}")
            @Email(message = "{validation.email.invalid}")
            String email,
            @NotBlank(message = "{validation.password.required}") String password,
            @NotBlank(message = "{validation.name.required}") String name,
            @NotBlank(message = "{validation.phone.required}")
            @ValidPhoneNumber
            String phoneNumber,
            /** 이메일 인증번호 확인(/api/auth/email/verify-otp)이 돌려준 값. 없거나 틀리면 EMAIL_NOT_VERIFIED. */
            String emailVerificationToken,
            /** 마케팅 정보 수신 동의(선택). 누락되면 동의하지 않은 것으로 본다. */
            Boolean marketingOptIn) {
    }

    public record SendEmailOtpRequest(
            @NotBlank(message = "{validation.email.required}")
            @Email(message = "{validation.email.invalid}")
            @Size(max = 254, message = "{validation.email.invalid}")
            String email) {
    }

    public record VerifyEmailOtpRequest(
            @NotBlank(message = "{validation.email.required}")
            @Email(message = "{validation.email.invalid}")
            String email,
            @NotBlank(message = "{validation.otp.required}") String code) {
    }

    public record EmailOtpVerifiedResponse(String emailVerificationToken) {
    }

    public record SendPhoneOtpRequest(
            @NotBlank(message = "{validation.phone.required}")
            @ValidPhoneNumber
            String phoneNumber) {
    }

    public record VerifyPhoneOtpRequest(
            @NotBlank(message = "{validation.phone.required}")
            @ValidPhoneNumber
            String phoneNumber,
            @NotBlank(message = "{validation.otp.required}") String code) {
    }

    /**
     * 소셜 로그인 회원의 온보딩 완료 요청(auth.api#42). 필수 약관 두 개는 true 여야 하고,
     * 문자 인증이 켜져 있으면(sms.verification-enabled) 전화번호는 직전에 인증한 번호와 같아야 한다.
     */
    public record OnboardingRequest(
            @NotBlank(message = "{validation.phone.required}")
            @ValidPhoneNumber
            String phoneNumber,
            Boolean agreeTerms,
            Boolean agreePrivacy,
            /** 마케팅 정보 수신 동의(선택). 누락되면 동의하지 않은 것으로 본다. */
            Boolean marketingOptIn) {
    }

    public record LoginRequest(String email, String password, Boolean rememberMe) {
    }

    /**
     * 내 정보 응답. {@code phoneNumber} 와 {@code marketingOptIn} 은 로컬 {@code members} 행이 있을 때만
     * 채워지며, 없는 경우 {@code null} 로 내려 기존 호출과의 하위 호환을 유지한다.
     *
     * @author lee-dohyun
     * @since 2026-12-25
     * @see <a href="https://github.com/lee-dohyun/auth.api/issues/117">auth.api#117</a>
     */
    public record MeResponse(String email, String name, String phoneNumber, Boolean marketingOptIn) {
        public MeResponse(String email, String name) {
            this(email, name, null, null);
        }
    }

    /**
     * 아이디 찾기 요청(gateway#463). {@code phoneNumber} 또는 {@code joinDate} 중 최소 하나를 입력해야 하며,
     * 둘 다 비어 있으면 컨트롤러가 400 을 반환한다.
     */
    public record FindIdRequest(
            @NotBlank(message = "{validation.name.required}") String name,
            String joinDate,
            String phoneNumber) {
    }

    public record FindIdResponse(String maskedEmail) {
    }

    public record ForgotPasswordRequest(
            @NotBlank @Email String email) {
    }

    public record ResetPasswordRequest(
            @NotBlank @Email String email,
            @NotBlank String token,
            @NotBlank(message = "{validation.password.required}") String newPassword) {
    }

    /**
     * 내 정보 수정 요청. 빈 문자열·{@code null} 항목은 수정하지 않고 유지하므로 {@code @NotBlank} 를 두지 않으며,
     * 비밀번호 최소 길이 정책은 Keycloak({@code PasswordPolicyViolationException})이 단일 기준으로 판정한다.
     *
     * @author lee-dohyun
     * @since 2026-12-25
     * @see <a href="https://github.com/lee-dohyun/auth.api/issues/117">auth.api#117</a>
     */
    public record UpdateMeRequest(
            @Email(message = "{validation.email.invalid}") @Size(max = 255) String email,
            @Size(max = 100) String name,
            @Size(max = 200) String password) {
    }

    /**
     * 마케팅 정보 수신 동의 변경 요청.
     *
     * @author lee-dohyun
     * @since 2026-12-25
     * @see <a href="https://github.com/lee-dohyun/auth.api/issues/117">auth.api#117</a>
     */
    public record UpdateMarketingRequest(@NotNull Boolean marketingOptIn) {
    }

    public record VerifyEmailRequest(
            @NotBlank String email,
            @NotBlank String token) {
    }

    public record ResendVerificationRequest(
            @NotBlank @Email String email) {
    }

    public record ErrorResponse(String error) {
    }
}
