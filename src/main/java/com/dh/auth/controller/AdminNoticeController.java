package com.dh.auth.controller;

import java.util.List;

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
import com.dh.auth.dto.NoticeDtos.AdminNoticeResponse;
import com.dh.auth.dto.NoticeDtos.SaveNoticeRequest;
import com.dh.auth.entity.Notice;
import com.dh.auth.service.NoticeService;

import jakarta.validation.Valid;

/**
 * 관리자 공지 작성·수정·삭제 API (gateway#417).
 *
 * <p>인증·인가는 {@link AdminAuthInterceptor} 가 담당한다({@code MEMBER_MANAGER} 또는 {@code SYSTEM_ADMIN}).
 * 개인정보가 없으므로 조회는 감사 기록을 남기지 않는다.
 */
@RestController
@RequestMapping("/api/admin/notices")
public class AdminNoticeController {

    private final NoticeService service;
    private final AdminAuditLogger adminAuditLogger;

    public AdminNoticeController(NoticeService service, AdminAuditLogger adminAuditLogger) {
        this.service = service;
        this.adminAuditLogger = adminAuditLogger;
    }

    @GetMapping
    public List<AdminNoticeResponse> list() {
        return service.listAll().stream().map(AdminNoticeResponse::from).toList();
    }

    @PostMapping
    public ResponseEntity<AdminNoticeResponse> create(
            @Valid @RequestBody SaveNoticeRequest request,
            @RequestAttribute(name = AdminAuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AdminPrincipal admin) {
        if (request.requestId() == null) {
            return ResponseEntity.badRequest().build();
        }
        NoticeService.Created result = service.create(request);
        if (result.created()) {
            audit(admin, "NOTICE_CREATE", result.notice());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(AdminNoticeResponse.from(result.notice()));
    }

    @PutMapping("/{publicId}")
    public ResponseEntity<AdminNoticeResponse> update(
            @PathVariable String publicId,
            @Valid @RequestBody SaveNoticeRequest request,
            @RequestAttribute(name = AdminAuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AdminPrincipal admin) {
        return service.update(publicId, request)
                .map(notice -> {
                    audit(admin, "NOTICE_UPDATE", notice);
                    return ResponseEntity.ok(AdminNoticeResponse.from(notice));
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{publicId}")
    public ResponseEntity<Void> delete(
            @PathVariable String publicId,
            @RequestAttribute(name = AdminAuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AdminPrincipal admin) {
        service.delete(publicId).ifPresent(notice -> audit(admin, "NOTICE_DELETE", notice));
        return ResponseEntity.noContent().build();
    }

    private void audit(AdminPrincipal admin, String action, Notice notice) {
        adminAuditLogger.record(admin, action, "NOTICE", notice.getPublicId(),
                "published=" + notice.isPublished() + ", title=" + notice.getTitle());
    }
}
