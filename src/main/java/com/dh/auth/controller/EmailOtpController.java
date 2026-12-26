package com.dh.auth.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.dto.AuthDtos.SendEmailOtpRequest;
import com.dh.auth.dto.AuthDtos.VerifyEmailOtpRequest;
import com.dh.auth.entity.SignupPurpose;

import jakarta.validation.Valid;

/** 회원가입 이메일 인증번호 (auth.api#110). 로그인 전에 부르므로 gateway 공개 경로에 등록돼 있다. */
@RestController
public class EmailOtpController {

    private final EmailOtpResponder emailOtp;

    public EmailOtpController(EmailOtpResponder emailOtp) {
        this.emailOtp = emailOtp;
    }

    @PostMapping("/api/auth/email/send-otp")
    public ResponseEntity<?> sendOtp(@Valid @RequestBody SendEmailOtpRequest request) {
        return emailOtp.send(request, SignupPurpose.CUSTOMER_SIGNUP);
    }

    @PostMapping("/api/auth/email/verify-otp")
    public ResponseEntity<?> verifyOtp(@Valid @RequestBody VerifyEmailOtpRequest request) {
        return emailOtp.verify(request, SignupPurpose.CUSTOMER_SIGNUP);
    }
}
