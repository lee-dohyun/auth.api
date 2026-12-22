package com.dh.auth.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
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
import com.dh.auth.dto.BusinessInquiryDtos.AdminBusinessInquiryResponse;
import com.dh.auth.dto.BusinessInquiryDtos.ChangeStatusRequest;
import com.dh.auth.entity.BusinessInquiry;
import com.dh.auth.entity.BusinessInquiryStatus;
import com.dh.auth.entity.BusinessInquiryType;
import com.dh.auth.service.BusinessInquiryService;

import jakarta.validation.Valid;

/**
 * 관리자 입점·광고 문의 조회·상태 변경 API (gateway#412).
 *
 * <p>인증·인가는 {@link AdminAuthInterceptor} 가 담당한다(입점 담당 {@code PARTNER} 또는
 * {@code SYSTEM_ADMIN}). 목록에 연락처가 있으므로 조회도 감사 기록을 남기며, 요약에는 개인정보를 넣지 않는다.
 */
@RestController
@RequestMapping("/api/admin/business-inquiries")
public class AdminBusinessInquiryController {

    private static final String AUDIT_TARGET = "BUSINESS_INQUIRY";

    private final BusinessInquiryService service;
    private final AdminAuditLogger adminAuditLogger;

    public AdminBusinessInquiryController(BusinessInquiryService service, AdminAuditLogger adminAuditLogger) {
        this.service = service;
        this.adminAuditLogger = adminAuditLogger;
    }

    @GetMapping
    public ResponseEntity<List<AdminBusinessInquiryResponse>> list(
            @RequestParam(required = false) BusinessInquiryType type,
            @RequestParam(required = false) BusinessInquiryStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestAttribute(name = AdminAuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AdminPrincipal admin) {
        Page<BusinessInquiry> result = service.listForAdmin(type, status, page, size);
        List<AdminBusinessInquiryResponse> body =
                result.getContent().stream().map(AdminBusinessInquiryResponse::from).toList();
        adminAuditLogger.record(admin, "BUSINESS_INQUIRY_LIST_VIEW", AUDIT_TARGET, null,
                "type=" + type + ", status=" + status + ", page=" + result.getNumber()
                        + ", size=" + result.getSize() + ", resultCount=" + body.size());
        return ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(result.getTotalElements()))
                .body(body);
    }

    @PatchMapping("/{publicId}/status")
    public ResponseEntity<AdminBusinessInquiryResponse> changeStatus(
            @PathVariable UUID publicId,
            @Valid @RequestBody ChangeStatusRequest request,
            @RequestAttribute(name = AdminAuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AdminPrincipal admin) {
        return service.changeStatus(publicId, request.status())
                .map(change -> {
                    if (change.changed()) {
                        adminAuditLogger.record(admin, "BUSINESS_INQUIRY_STATUS_CHANGE", AUDIT_TARGET,
                                publicId.toString(),
                                "status=" + change.previous() + "->" + change.inquiry().getStatus());
                    }
                    return ResponseEntity.ok(AdminBusinessInquiryResponse.from(change.inquiry()));
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
