package com.dh.auth.controller;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import com.dh.auth.config.Messages;
import com.dh.auth.dto.AuthDtos.EmailOtpVerifiedResponse;
import com.dh.auth.dto.AuthDtos.ErrorResponse;
import com.dh.auth.dto.AuthDtos.SendEmailOtpRequest;
import com.dh.auth.dto.AuthDtos.VerifyEmailOtpRequest;
import com.dh.auth.entity.SignupPurpose;
import com.dh.auth.service.EmailOtpService;
import com.dh.auth.service.EmailOtpService.EmailOtpException;
import com.dh.auth.service.EmailOtpService.EmailOtpSendFailedException;
import com.dh.auth.service.EmailOtpService.EmailOtpThrottledException;

/** 이메일 인증번호 발송·확인 결과를 HTTP 응답으로 바꾼다. 용도별 컨트롤러가 함께 쓴다 (gateway#433). */
@Component
class EmailOtpResponder {

    private final EmailOtpService service;
    private final Messages messages;

    EmailOtpResponder(EmailOtpService service, Messages messages) {
        this.service = service;
        this.messages = messages;
    }

    ResponseEntity<?> send(SendEmailOtpRequest request, SignupPurpose purpose) {
        try {
            service.sendOtp(request.email(), purpose);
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

    ResponseEntity<?> verify(VerifyEmailOtpRequest request, SignupPurpose purpose) {
        try {
            return ResponseEntity.ok(new EmailOtpVerifiedResponse(
                    service.verifyOtp(request.email(), purpose, request.code())));
        } catch (EmailOtpException e) {
            return ResponseEntity.badRequest().body(new ErrorResponse(messages.get(e.getMessageKey())));
        }
    }
}
