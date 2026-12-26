package com.dh.auth.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 협력사 화면 가입 요청/응답 DTO (gateway#433). 길이 상한은 product.api sellers 열 길이에 맞췄다. */
public final class PartnerSignupDtos {

    /** 한 줄 입력에 줄바꿈·제어문자가 섞이는 것을 막는다. */
    private static final String SINGLE_LINE = "\\P{Cntrl}*";

    private PartnerSignupDtos() {
    }

    /** 판매자 번호와 상태는 받지 않는다. 본문에 있어도 읽지 않는다. */
    public record PartnerSignupRequest(
            @NotBlank(message = "{validation.email.required}")
            @Email(message = "{validation.email.invalid}")
            @Size(max = 200, message = "{validation.email.invalid}")
            String email,
            @NotBlank String emailVerificationToken,
            @NotBlank(message = "{validation.password.required}") @Size(max = 128) String password,
            @NotBlank @Size(max = 200) @Pattern(regexp = SINGLE_LINE) String name,
            @NotBlank @Pattern(regexp = "\\d{3}-?\\d{2}-?\\d{5}") String businessRegistrationNo,
            @Size(max = 30) @Pattern(regexp = SINGLE_LINE) String mailOrderSalesNo,
            @NotBlank @Size(max = 100) @Pattern(regexp = SINGLE_LINE) String representativeName,
            @NotBlank @Size(max = 300) @Pattern(regexp = SINGLE_LINE) String address,
            @NotBlank @Pattern(regexp = "(?=(?:\\D*\\d){8})[0-9+() -]{8,20}") String phone,
            @NotNull @AssertTrue Boolean privacyConsent) {
    }

    public record PartnerAccountResponse(String username) {
    }
}
