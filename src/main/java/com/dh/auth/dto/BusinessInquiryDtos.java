package com.dh.auth.dto;

import java.time.Instant;
import java.util.UUID;

import com.dh.auth.entity.BusinessInquiry;
import com.dh.auth.entity.BusinessInquiryStatus;
import com.dh.auth.entity.BusinessInquiryType;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 사업 문의(입점·광고) 요청/응답 DTO (gateway#412). */
public final class BusinessInquiryDtos {

    /** 한 줄 입력에 줄바꿈·제어문자가 섞이는 것을 막는다. */
    private static final String SINGLE_LINE = "\\P{Cntrl}*";

    private BusinessInquiryDtos() {
    }

    /**
     * @param requestId 폼이 제출마다 만드는 멱등성 키
     * @param phone     회사 대표번호·내선도 받아야 해서 휴대폰 전용 {@code ValidPhoneNumber} 를 쓰지 않는다
     * @param website   honeypot. 화면에서 숨긴 칸이라 사람은 채우지 않는다 — 값이 있으면 자동 제출로 보고 400
     * @param privacyConsent 개인정보 수집·이용 동의. {@code true} 가 아니면(빠져도) 400
     */
    public record CreateBusinessInquiryRequest(
            @NotNull UUID requestId,
            @NotNull BusinessInquiryType type,
            @NotBlank @Size(max = 100) @Pattern(regexp = SINGLE_LINE) String companyName,
            @NotBlank @Size(max = 50) @Pattern(regexp = SINGLE_LINE) String contactName,
            @NotBlank @Pattern(regexp = "(?=(?:\\D*\\d){8})[0-9+() -]{8,20}") String phone,
            @NotBlank @Email @Size(max = 254) @Pattern(regexp = SINGLE_LINE) String email,
            // NUL 은 Postgres TEXT 에 저장할 수 없어 500 이 된다.
            @NotBlank @Size(max = 5000) @Pattern(regexp = "[^\\x00]*") String content,
            @Size(max = 0) String website,
            @NotNull @AssertTrue Boolean privacyConsent) {
    }

    /** 접수 확인. 누구나 부르는 API 라 입력한 개인정보를 되돌려 주지 않는다. */
    public record BusinessInquiryReceipt(UUID publicId, BusinessInquiryType type, Instant createdAt) {

        public static BusinessInquiryReceipt from(BusinessInquiry entity) {
            return new BusinessInquiryReceipt(entity.getPublicId(), entity.getType(), entity.getCreatedAt());
        }
    }

    public record ChangeStatusRequest(@NotNull BusinessInquiryStatus status) {
    }

    public record AdminBusinessInquiryResponse(
            UUID publicId,
            BusinessInquiryType type,
            String companyName,
            String contactName,
            String phone,
            String email,
            String content,
            BusinessInquiryStatus status,
            Instant createdAt,
            Instant updatedAt) {

        public static AdminBusinessInquiryResponse from(BusinessInquiry entity) {
            return new AdminBusinessInquiryResponse(
                    entity.getPublicId(),
                    entity.getType(),
                    entity.getCompanyName(),
                    entity.getContactName(),
                    entity.getPhone(),
                    entity.getEmail(),
                    entity.getContent(),
                    entity.getStatus(),
                    entity.getCreatedAt(),
                    entity.getUpdatedAt());
        }
    }
}
