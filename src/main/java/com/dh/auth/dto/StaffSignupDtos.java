package com.dh.auth.dto;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.dh.auth.entity.StaffRole;
import com.dh.auth.entity.StaffSignupApplication;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 관리자 화면 직원 가입 요청/응답 DTO (gateway#434). */
public final class StaffSignupDtos {

    private StaffSignupDtos() {
    }

    /** 역할은 받지 않는다. 본문에 있어도 읽지 않는다. */
    public record StaffSignupRequest(
            @NotBlank(message = "{validation.email.required}")
            @Email(message = "{validation.email.invalid}")
            @Size(max = 200, message = "{validation.email.invalid}")
            String email,
            @NotBlank String emailVerificationToken,
            @NotBlank(message = "{validation.password.required}") @Size(max = 128) String password,
            @NotBlank @Size(max = 100) @Pattern(regexp = "\\P{Cntrl}*") String name,
            @NotNull @AssertTrue Boolean privacyConsent) {
    }

    public record ApproveStaffSignupRequest(@NotEmpty Set<@NotNull StaffRole> roles) {
    }

    /** {@code accountReady} 가 false 인 APPROVED 는 승인을 다시 눌러 계정을 만들어야 한다. */
    public record StaffSignupResponse(
            UUID publicId,
            String email,
            String name,
            String status,
            List<String> roles,
            boolean accountReady,
            Instant submittedAt,
            Instant decidedAt) {

        public static StaffSignupResponse from(StaffSignupApplication a) {
            return new StaffSignupResponse(a.getPublicId(), a.getEmail(), a.getName(), a.getStatus().name(),
                    a.getGrantedRoles(), a.getProvisionedAt() != null, a.getSubmittedAt(), a.getDecidedAt());
        }
    }
}
