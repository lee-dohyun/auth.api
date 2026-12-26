package com.dh.auth.controller;

import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;

import com.dh.auth.audit.AdminAuditLogger;
import com.dh.auth.config.AdminAuthInterceptor;
import com.dh.auth.config.AdminPrincipal;
import com.dh.auth.dto.AuthDtos.ErrorResponse;
import com.dh.auth.dto.StaffSignupDtos.ApproveStaffSignupRequest;
import com.dh.auth.dto.StaffSignupDtos.StaffSignupResponse;
import com.dh.auth.entity.StaffSignupApplication;
import com.dh.auth.entity.StaffSignupStatus;
import com.dh.auth.service.StaffSignupService;
import com.dh.auth.service.StaffSignupService.Outcome;
import com.dh.auth.service.StaffSignupService.Result;

import jakarta.validation.Valid;

/**
 * 직원 가입 신청 심사 API (gateway#434). 인가는 {@link AdminAuthInterceptor}({@code SYSTEM_ADMIN} 만).
 * 목록에 이름·이메일이 있으므로 조회도 감사 기록을 남기며, 요약에는 개인정보를 넣지 않는다.
 */
@RestController
@RequestMapping("/api/admin/staff-signups")
public class AdminStaffSignupController {

    private static final Logger log = LoggerFactory.getLogger(AdminStaffSignupController.class);
    private static final String AUDIT_TARGET = "STAFF_SIGNUP";

    private final StaffSignupService service;
    private final AdminAuditLogger adminAuditLogger;

    public AdminStaffSignupController(StaffSignupService service, AdminAuditLogger adminAuditLogger) {
        this.service = service;
        this.adminAuditLogger = adminAuditLogger;
    }

    @GetMapping
    public ResponseEntity<List<StaffSignupResponse>> list(
            @RequestParam(required = false) StaffSignupStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestAttribute(name = AdminAuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AdminPrincipal admin) {
        Page<StaffSignupApplication> result = service.list(status, page, size);
        List<StaffSignupResponse> body = result.getContent().stream().map(StaffSignupResponse::from).toList();
        adminAuditLogger.record(admin, "STAFF_SIGNUP_LIST_VIEW", AUDIT_TARGET, null,
                "status=" + status + ", page=" + result.getNumber() + ", size=" + result.getSize()
                        + ", resultCount=" + body.size());
        return ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(result.getTotalElements()))
                .body(body);
    }

    @PostMapping("/{publicId}/approve")
    public ResponseEntity<?> approve(
            @PathVariable UUID publicId,
            @Valid @RequestBody ApproveStaffSignupRequest request,
            @RequestAttribute(name = AdminAuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AdminPrincipal admin) {
        Result result;
        try {
            result = service.approve(publicId, request.roles()).orElse(null);
        } catch (RestClientException e) {
            log.error("직원 가입 승인 뒤 계정을 만들지 못했다 - publicId={}", publicId, e);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new ErrorResponse("계정을 만들지 못했습니다. 잠시 후 다시 승인해 주세요."));
        }
        return respond(result, admin, "STAFF_SIGNUP_APPROVE");
    }

    @PostMapping("/{publicId}/reject")
    public ResponseEntity<?> reject(
            @PathVariable UUID publicId,
            @RequestAttribute(name = AdminAuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AdminPrincipal admin) {
        return respond(service.reject(publicId).orElse(null), admin, "STAFF_SIGNUP_REJECT");
    }

    private ResponseEntity<?> respond(Result result, AdminPrincipal admin, String action) {
        if (result == null) {
            return ResponseEntity.notFound().build();
        }
        StaffSignupApplication application = result.application();
        if (result.outcome() == Outcome.DONE) {
            List<String> roles = application.getGrantedRoles();
            adminAuditLogger.record(admin, action, AUDIT_TARGET, application.getPublicId().toString(),
                    roles.isEmpty() ? null : "roles=" + String.join(",", roles));
        }
        return switch (result.outcome()) {
            case DONE, UNCHANGED -> ResponseEntity.ok(StaffSignupResponse.from(application));
            case ALREADY_DECIDED -> conflict("이미 처리된 신청입니다. 목록을 새로고침해 주세요.");
            case EMAIL_IN_USE -> conflict("같은 이메일의 직원 계정이 이미 있어 승인할 수 없습니다.");
        };
    }

    private static ResponseEntity<ErrorResponse> conflict(String message) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse(message));
    }
}
