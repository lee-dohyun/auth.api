package com.dh.auth.dto;

import java.time.Instant;

import com.dh.auth.entity.CustomerInquiry;
import com.dh.auth.entity.InquiryCategory;
import com.dh.auth.entity.InquiryStatus;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 1:1 고객 문의 요청/응답 DTO (gateway#335). */
public final class InquiryDtos {

    private InquiryDtos() {
    }

    public record CreateInquiryRequest(
            @NotNull InquiryCategory category,
            Long orderId,
            @NotBlank @Size(min = 1, max = 200) String title,
            @NotBlank @Size(min = 1, max = 5000) String content) {
    }

    public record UpdateInquiryRequest(
            @NotNull InquiryCategory category,
            Long orderId,
            @NotBlank @Size(min = 1, max = 200) String title,
            @NotBlank @Size(min = 1, max = 5000) String content) {
    }

    public record AnswerInquiryRequest(
            @NotBlank @Size(min = 1, max = 5000) String answerContent) {
    }

    public record InquiryResponse(
            Long id,
            Long orderId,
            InquiryCategory category,
            String title,
            String content,
            InquiryStatus status,
            String answerContent,
            Instant answeredAt,
            Instant createdAt,
            Instant updatedAt) {

        public static InquiryResponse from(CustomerInquiry entity) {
            return new InquiryResponse(
                    entity.getId(),
                    entity.getOrderId(),
                    entity.getCategory(),
                    entity.getTitle(),
                    entity.getContent(),
                    entity.getStatus(),
                    entity.getAnswerContent(),
                    entity.getAnsweredAt(),
                    entity.getCreatedAt(),
                    entity.getUpdatedAt());
        }
    }

    public record AdminInquiryResponse(
            Long id,
            String userId,
            Long orderId,
            InquiryCategory category,
            String title,
            String content,
            InquiryStatus status,
            String answerContent,
            String answeredBySub,
            Instant answeredAt,
            Instant createdAt,
            Instant updatedAt) {

        public static AdminInquiryResponse from(CustomerInquiry entity) {
            return new AdminInquiryResponse(
                    entity.getId(),
                    entity.getUserId(),
                    entity.getOrderId(),
                    entity.getCategory(),
                    entity.getTitle(),
                    entity.getContent(),
                    entity.getStatus(),
                    entity.getAnswerContent(),
                    entity.getAnsweredBySub(),
                    entity.getAnsweredAt(),
                    entity.getCreatedAt(),
                    entity.getUpdatedAt());
        }
    }
}
