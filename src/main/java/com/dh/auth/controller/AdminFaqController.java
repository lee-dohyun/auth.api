package com.dh.auth.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.audit.AdminAuditLogger;
import com.dh.auth.config.AdminAuthInterceptor;
import com.dh.auth.config.AdminPrincipal;
import com.dh.auth.dto.FaqDtos.AdminFaqResponse;
import com.dh.auth.dto.FaqDtos.SaveFaqRequest;
import com.dh.auth.entity.Faq;
import com.dh.auth.service.FaqService;

import jakarta.validation.Valid;

/**
 * 관리자 FAQ 작성·수정·삭제 API (gateway#417).
 *
 * <p>인증·인가는 {@link AdminAuthInterceptor} 가 담당한다({@code MEMBER_MANAGER} 또는 {@code SYSTEM_ADMIN}).
 * 개인정보가 없으므로 조회는 감사 기록을 남기지 않는다.
 */
@RestController
@RequestMapping("/api/admin/faqs")
public class AdminFaqController {

    private final FaqService service;
    private final AdminAuditLogger adminAuditLogger;

    public AdminFaqController(FaqService service, AdminAuditLogger adminAuditLogger) {
        this.service = service;
        this.adminAuditLogger = adminAuditLogger;
    }

    @GetMapping
    public List<AdminFaqResponse> list() {
        return service.listAll().stream().map(AdminFaqResponse::from).toList();
    }

    @PostMapping
    public ResponseEntity<AdminFaqResponse> create(
            @Valid @RequestBody SaveFaqRequest request,
            @RequestAttribute(name = AdminAuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AdminPrincipal admin) {
        if (request.requestId() == null) {
            return ResponseEntity.badRequest().build();
        }
        FaqService.Created result = service.create(request);
        if (result.created()) {
            audit(admin, "FAQ_CREATE", result.faq());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(AdminFaqResponse.from(result.faq()));
    }

    @PutMapping("/{publicId}")
    public ResponseEntity<AdminFaqResponse> update(
            @PathVariable UUID publicId,
            @Valid @RequestBody SaveFaqRequest request,
            @RequestAttribute(name = AdminAuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AdminPrincipal admin) {
        return service.update(publicId, request)
                .map(faq -> {
                    audit(admin, "FAQ_UPDATE", faq);
                    return ResponseEntity.ok(AdminFaqResponse.from(faq));
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{publicId}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID publicId,
            @RequestAttribute(name = AdminAuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AdminPrincipal admin) {
        service.delete(publicId).ifPresent(faq -> audit(admin, "FAQ_DELETE", faq));
        return ResponseEntity.noContent().build();
    }

    private void audit(AdminPrincipal admin, String action, Faq faq) {
        adminAuditLogger.record(admin, action, "FAQ", faq.getPublicId().toString(),
                "published=" + faq.isPublished() + ", question=" + faq.getQuestion());
    }
}
