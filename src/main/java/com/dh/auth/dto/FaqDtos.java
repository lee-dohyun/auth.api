package com.dh.auth.dto;

import java.time.Instant;
import java.util.UUID;

import com.dh.auth.entity.Faq;
import com.dh.auth.entity.FaqCategory;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** FAQ 요청/응답 DTO (gateway#417). */
public final class FaqDtos {

    /** 한 줄 입력에 줄바꿈·제어문자가 섞이는 것을 막는다. */
    private static final String SINGLE_LINE = "\\P{Cntrl}*";
    /** NUL 은 Postgres TEXT 에 저장할 수 없어 500 이 된다. */
    private static final String NO_NUL = "[^\\x00]*";

    private FaqDtos() {
    }

    /** @param requestId 작성 화면이 제출마다 만드는 멱등성 키. 수정에서는 쓰지 않는다 */
    public record SaveFaqRequest(
            UUID requestId,
            @NotNull FaqCategory category,
            @NotBlank @Size(max = 200) @Pattern(regexp = SINGLE_LINE) String question,
            @NotBlank @Size(max = 5000) @Pattern(regexp = NO_NUL) String answer,
            @NotNull @Min(0) @Max(9999) Integer sortOrder,
            @NotNull Boolean published) {
    }

    public record PublicFaq(
            UUID publicId,
            FaqCategory category,
            String question,
            String answer) {

        public static PublicFaq from(Faq entity) {
            return new PublicFaq(
                    entity.getPublicId(),
                    entity.getCategory(),
                    entity.getQuestion(),
                    entity.getAnswer());
        }
    }

    public record AdminFaqResponse(
            UUID publicId,
            FaqCategory category,
            String question,
            String answer,
            int sortOrder,
            boolean published,
            Instant updatedAt) {

        public static AdminFaqResponse from(Faq entity) {
            return new AdminFaqResponse(
                    entity.getPublicId(),
                    entity.getCategory(),
                    entity.getQuestion(),
                    entity.getAnswer(),
                    entity.getSortOrder(),
                    entity.isPublished(),
                    entity.getUpdatedAt());
        }
    }
}
