package com.dh.auth.controller;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.config.Messages;
import com.dh.auth.dto.AuthDtos.EmailOtpVerifiedResponse;
import com.dh.auth.dto.AuthDtos.ErrorResponse;
import com.dh.auth.dto.AuthDtos.SendEmailOtpRequest;
import com.dh.auth.dto.AuthDtos.VerifyEmailOtpRequest;
import com.dh.auth.service.EmailOtpService;
import com.dh.auth.service.EmailOtpService.EmailOtpException;
import com.dh.auth.service.EmailOtpService.EmailOtpSendFailedException;
import com.dh.auth.service.EmailOtpService.EmailOtpThrottledException;

import jakarta.validation.Valid;

/** 회원가입 이메일 인증번호 (auth.api#110). 로그인 전에 부르므로 gateway 공개 경로에 등록돼 있다. */
@RestController
public class EmailOtpController {

    private final EmailOtpService service;
    private final Messages messages;

    public EmailOtpController(EmailOtpService service, Messages messages) {
        this.service = service;
        this.messages = messages;
    }

    @PostMapping("/api/auth/email/send-otp")
    public ResponseEntity<?> sendOtp(@Valid @RequestBody SendEmailOtpRequest request) {
        try {
            service.sendOtp(request.email());
        } catch (EmailOtpThrottledException e) {
            ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS);
            if (e.getRetryAfterSeconds() == null) {
                return response.body(new ErrorResponse(messages.get(e.getMessageKey())));
            }
            return response.header(HttpHeaders.RETRY_AFTER, String.valueOf(e.getRetryAfterSeconds()))
                    .body(new ErrorResponse(messages.get(e.getMessageKey(), e.getRetryAfterSeconds())));
        } catch (EmailOtpSendFailedException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new ErrorResponse(messages.get(e.getMessageKey())));
        }
        return ResponseEntity.ok().build();
    }

    @PostMapping("/api/auth/email/verify-otp")
    public ResponseEntity<?> verifyOtp(@Valid @RequestBody VerifyEmailOtpRequest request) {
        try {
            return ResponseEntity.ok(
                    new EmailOtpVerifiedResponse(service.verifyOtp(request.email(), request.code())));
        } catch (EmailOtpException e) {
            return ResponseEntity.badRequest().body(new ErrorResponse(messages.get(e.getMessageKey())));
        }
    }
}
