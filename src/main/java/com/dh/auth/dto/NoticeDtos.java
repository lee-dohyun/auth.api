package com.dh.auth.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.dh.auth.entity.Notice;
import com.dh.auth.entity.NoticeCategory;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 공지 요청/응답 DTO (gateway#417). */
public final class NoticeDtos {

    /** 한 줄 입력에 줄바꿈·제어문자가 섞이는 것을 막는다. */
    private static final String SINGLE_LINE = "\\P{Cntrl}*";
    /** NUL 은 Postgres TEXT 에 저장할 수 없어 500 이 된다. */
    private static final String NO_NUL = "[^\\x00]*";

    private NoticeDtos() {
    }

    /** @param requestId 작성 화면이 제출마다 만드는 멱등성 키. 수정에서는 쓰지 않는다 */
    public record SaveNoticeRequest(
            UUID requestId,
            @NotNull NoticeCategory category,
            @NotBlank @Size(max = 200) @Pattern(regexp = SINGLE_LINE) String title,
            @NotBlank @Size(max = 10000) @Pattern(regexp = NO_NUL) String body,
            @NotNull LocalDate postedOn,
            @NotNull Boolean published) {
    }

    /** 목록 한 줄. 본문은 상세에만 싣는다. */
    public record NoticeSummary(
            String publicId,
            NoticeCategory category,
            String title,
            LocalDate postedOn) {

        public static NoticeSummary from(Notice entity) {
            return new NoticeSummary(
                    entity.getPublicId(),
                    entity.getCategory(),
                    entity.getTitle(),
                    entity.getPostedOn());
        }
    }

    public record NoticeDetail(
            String publicId,
            NoticeCategory category,
            String title,
            String body,
            LocalDate postedOn) {

        public static NoticeDetail from(Notice entity) {
            return new NoticeDetail(
                    entity.getPublicId(),
                    entity.getCategory(),
                    entity.getTitle(),
                    entity.getBody(),
                    entity.getPostedOn());
        }
    }

    public record AdminNoticeResponse(
            String publicId,
            NoticeCategory category,
            String title,
            String body,
            LocalDate postedOn,
            boolean published,
            Instant updatedAt) {

        public static AdminNoticeResponse from(Notice entity) {
            return new AdminNoticeResponse(
                    entity.getPublicId(),
                    entity.getCategory(),
                    entity.getTitle(),
                    entity.getBody(),
                    entity.getPostedOn(),
                    entity.isPublished(),
                    entity.getUpdatedAt());
        }
    }
}
