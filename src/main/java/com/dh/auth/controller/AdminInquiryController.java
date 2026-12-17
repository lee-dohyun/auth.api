package com.dh.auth.controller;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.audit.AdminAuditLogger;
import com.dh.auth.config.AdminAuthInterceptor;
import com.dh.auth.config.AdminPrincipal;
import com.dh.auth.dto.InquiryDtos.AdminInquiryResponse;
import com.dh.auth.dto.InquiryDtos.AnswerInquiryRequest;
import com.dh.auth.entity.CustomerInquiry;
import com.dh.auth.entity.InquiryStatus;
import com.dh.auth.service.InquiryService;

import jakarta.validation.Valid;

/**
 * 관리자 1:1 고객 문의 조회·답변 API (gateway#335).
 *
 * <p>인증·인가는 {@link AdminAuthInterceptor} 가 담당한다({@code MEMBER_MANAGER} 또는
 * {@code SYSTEM_ADMIN}). 답변 등록 시 {@link AdminAuditLogger} 에 개인정보 원문 없이
 * 감사 기록({@code INQUIRY_ANSWER})을 남긴다.
 */
@Validated
@RestController
@RequestMapping("/api/admin/inquiries")
public class AdminInquiryController {

    private final InquiryService inquiryService;
    private final AdminAuditLogger adminAuditLogger;

    public AdminInquiryController(
            InquiryService inquiryService,
            AdminAuditLogger adminAuditLogger) {
        this.inquiryService = inquiryService;
        this.adminAuditLogger = adminAuditLogger;
    }

    @GetMapping
    public ResponseEntity<List<AdminInquiryResponse>> list(
            @RequestParam(required = false) InquiryStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Page<CustomerInquiry> result = inquiryService.listForAdmin(status, page, size);
        List<AdminInquiryResponse> body = result.getContent().stream().map(AdminInquiryResponse::from).toList();
        return ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(result.getTotalElements()))
                .body(body);
    }

    @GetMapping("/{id}")
    public ResponseEntity<AdminInquiryResponse> detail(@PathVariable Long id) {
        return inquiryService.getForAdmin(id)
                .map(inquiry -> ResponseEntity.ok(AdminInquiryResponse.from(inquiry)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PatchMapping("/{id}/answer")
    public ResponseEntity<AdminInquiryResponse> answer(
            @PathVariable Long id,
            @Valid @RequestBody AnswerInquiryRequest request,
            @RequestAttribute(name = AdminAuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AdminPrincipal admin) {
        String answeredBySub = admin != null ? admin.actorId() : "unknown";
        return inquiryService.answer(id, request.answerContent(), answeredBySub)
                .map(updated -> {
                    // 답변 본문·문의 제목에는 개인정보가 섞일 수 있어 감사 요약에는 메타데이터만 기록한다.
                    adminAuditLogger.record(
                            admin,
                            "INQUIRY_ANSWER",
                            "INQUIRY",
                            String.valueOf(updated.getId()),
                            "category=" + updated.getCategory()
                                    + ", answerLength=" + updated.getAnswerContent().length());
                    return ResponseEntity.ok(AdminInquiryResponse.from(updated));
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
