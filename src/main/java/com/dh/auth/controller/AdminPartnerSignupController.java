package com.dh.auth.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.audit.AdminAuditLogger;
import com.dh.auth.config.AdminAuthInterceptor;
import com.dh.auth.config.AdminPrincipal;
import com.dh.auth.dto.AuthDtos.ErrorResponse;
import com.dh.auth.dto.PartnerSignupDtos.PartnerAccountResponse;
import com.dh.auth.service.PartnerSignupService;
import com.dh.auth.service.PartnerSignupService.Activation;

/** 화면으로 가입한 판매자를 승인한 뒤 로그인 계정을 여는 관리자 API (gateway#433). 인가는 {@link AdminAuthInterceptor}. */
@RestController
public class AdminPartnerSignupController {

    private final PartnerSignupService service;
    private final AdminAuditLogger adminAuditLogger;

    public AdminPartnerSignupController(PartnerSignupService service, AdminAuditLogger adminAuditLogger) {
        this.service = service;
        this.adminAuditLogger = adminAuditLogger;
    }

    @PostMapping("/api/admin/partner-signups/{sellerId}/account")
    public ResponseEntity<?> activate(
            @PathVariable long sellerId,
            @RequestAttribute(name = AdminAuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AdminPrincipal admin) {
        Activation activation = service.activate(sellerId);
        return switch (activation.status()) {
            case CREATED -> {
                adminAuditLogger.record(admin, "PARTNER_SIGNUP_ACCOUNT_CREATE", "SELLER", String.valueOf(sellerId), null);
                yield ResponseEntity.status(HttpStatus.CREATED).body(new PartnerAccountResponse(activation.username()));
            }
            case ALREADY_ACTIVE -> ResponseEntity.ok(new PartnerAccountResponse(activation.username()));
            case NO_APPLICATION -> ResponseEntity.notFound().build();
            case SELLER_NOT_ACTIVE -> conflict("운영 중(승인된) 판매자에게만 계정을 만들 수 있습니다.");
            case EMAIL_IN_USE -> conflict("같은 이메일의 파트너 계정이 이미 있어 계정을 만들지 못했습니다.");
        };
    }

    private static ResponseEntity<ErrorResponse> conflict(String message) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse(message));
    }
}
