package com.dh.auth.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.dto.AuthDtos.ErrorResponse;
import com.dh.auth.dto.AuthDtos.SendEmailOtpRequest;
import com.dh.auth.dto.AuthDtos.VerifyEmailOtpRequest;
import com.dh.auth.dto.StaffSignupDtos.StaffSignupRequest;
import com.dh.auth.entity.SignupPurpose;
import com.dh.auth.service.StaffSignupService;

import jakarta.validation.Valid;

/**
 * 관리자 화면 직원 가입 신청 (gateway#434). admin.front 서버만 부른다. {@code /internal/**} 에 둔 이유는
 * {@link InternalPartnerSignupController} 와 같다.
 */
@RestController
@RequestMapping("/internal/staff-signup")
public class InternalStaffSignupController {

    private final EmailOtpResponder emailOtp;
    private final StaffSignupService service;

    public InternalStaffSignupController(EmailOtpResponder emailOtp, StaffSignupService service) {
        this.emailOtp = emailOtp;
        this.service = service;
    }

    @PostMapping("/send-otp")
    public ResponseEntity<?> sendOtp(@Valid @RequestBody SendEmailOtpRequest request) {
        return emailOtp.send(request, SignupPurpose.STAFF_SIGNUP);
    }

    @PostMapping("/verify-otp")
    public ResponseEntity<?> verifyOtp(@Valid @RequestBody VerifyEmailOtpRequest request) {
        return emailOtp.verify(request, SignupPurpose.STAFF_SIGNUP);
    }

    @PostMapping
    public ResponseEntity<?> apply(@Valid @RequestBody StaffSignupRequest request) {
        return service.apply(request)
                ? ResponseEntity.accepted().build()
                : ResponseEntity.badRequest().body(new ErrorResponse("EMAIL_NOT_VERIFIED"));
    }
}
