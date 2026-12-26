package com.dh.auth.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;

import com.dh.auth.config.Messages;
import com.dh.auth.dto.AuthDtos.ErrorResponse;
import com.dh.auth.dto.AuthDtos.SendEmailOtpRequest;
import com.dh.auth.dto.AuthDtos.VerifyEmailOtpRequest;
import com.dh.auth.dto.PartnerSignupDtos.PartnerSignupRequest;
import com.dh.auth.entity.SignupPurpose;
import com.dh.auth.service.PartnerSignupService;

import jakarta.validation.Valid;

/**
 * 협력사 화면 가입 (gateway#433). partner.front 서버만 부른다.
 *
 * <p>{@code /api/auth/**} 에 두지 않은 이유: 그 경로는 고객 도메인에서도 열려 있어 partner.posselect.com 의
 * 발송·신청 한도를 비켜 갈 수 있다. {@code /internal/**} 은 게이트웨이에 라우트가 없다.
 */
@RestController
@RequestMapping("/internal/partner-signup")
public class InternalPartnerSignupController {

    private static final Logger log = LoggerFactory.getLogger(InternalPartnerSignupController.class);

    private final EmailOtpResponder emailOtp;
    private final PartnerSignupService service;
    private final Messages messages;

    public InternalPartnerSignupController(
            EmailOtpResponder emailOtp, PartnerSignupService service, Messages messages) {
        this.emailOtp = emailOtp;
        this.service = service;
        this.messages = messages;
    }

    @PostMapping("/send-otp")
    public ResponseEntity<?> sendOtp(@Valid @RequestBody SendEmailOtpRequest request) {
        return emailOtp.send(request, SignupPurpose.PARTNER_SIGNUP);
    }

    @PostMapping("/verify-otp")
    public ResponseEntity<?> verifyOtp(@Valid @RequestBody VerifyEmailOtpRequest request) {
        return emailOtp.verify(request, SignupPurpose.PARTNER_SIGNUP);
    }

    @PostMapping
    public ResponseEntity<?> apply(@Valid @RequestBody PartnerSignupRequest request) {
        try {
            if (!service.apply(request)) {
                return ResponseEntity.badRequest().body(new ErrorResponse("EMAIL_NOT_VERIFIED"));
            }
        } catch (RestClientException e) {
            log.error("협력사 가입 신청을 product.api 에 전달하지 못했다", e);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new ErrorResponse(messages.get("signupApplication.serviceUnavailable")));
        }
        return ResponseEntity.accepted().build();
    }
}
