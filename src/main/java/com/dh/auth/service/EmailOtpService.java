package com.dh.auth.service;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import com.dh.auth.config.Messages;
import com.dh.auth.entity.SignupPurpose;

/**
 * 가입 이메일 인증번호 발송·확인 (auth.api#110). 고객·협력사 가입이 함께 쓰고 용도로 가른다(gateway#433). 문자 인증을 끈 동안 가입의 본인 확인을 맡는다.
 *
 * <p>이미 가입된 주소에도 똑같이 보내고 똑같이 답한다. 가입 여부는 주소의 주인임을 확인한 뒤(가입 요청의 409)에만
 * 드러난다.
 */
@Service
public class EmailOtpService {

    private static final Logger log = LoggerFactory.getLogger(EmailOtpService.class);

    /** 게이트웨이가 3초에 끊으므로 그보다 짧게 기다린다. */
    private static final long SEND_WAIT_MILLIS = 2000;

    private final EmailOtpStore store;
    private final EmailVerificationService mailService;
    private final Messages messages;

    public EmailOtpService(EmailOtpStore store, EmailVerificationService mailService, Messages messages) {
        this.store = store;
        this.mailService = mailService;
        this.messages = messages;
    }

    /** 사용자에게 보일 문구의 메시지 키를 들고 나간다. 문구는 컨트롤러가 요청 언어로 바꾼다. */
    public static class EmailOtpException extends RuntimeException {
        private final String messageKey;

        public EmailOtpException(String messageKey) {
            super(messageKey);
            this.messageKey = messageKey;
        }

        public String getMessageKey() {
            return messageKey;
        }
    }

    /** 재발송 간격이나 하루 상한에 걸렸다. */
    public static class EmailOtpThrottledException extends EmailOtpException {
        private final Long retryAfterSeconds;

        public EmailOtpThrottledException(String messageKey, Long retryAfterSeconds) {
            super(messageKey);
            this.retryAfterSeconds = retryAfterSeconds;
        }

        /** 하루 상한이면 null. */
        public Long getRetryAfterSeconds() {
            return retryAfterSeconds;
        }
    }

    /** 메일 서버가 발송을 받아 주지 않았다. */
    public static class EmailOtpSendFailedException extends EmailOtpException {
        public EmailOtpSendFailedException() {
            super("emailOtp.serviceUnavailable");
        }
    }

    /**
     * 인증번호를 저장(커밋)한 뒤 메일을 보낸다. 메일 서버가 2초 안에 거절하면 실패로 알리고, 그때까지 답이 없으면
     * 발송을 계속 두고 성공으로 답한다. 메일 서버가 받은 뒤의 반송은 여기서 알 수 없다(gateway#358).
     */
    public void sendOtp(String email, SignupPurpose purpose) {
        String code;
        try {
            code = store.issue(email, purpose);
        } catch (DataIntegrityViolationException e) {
            // 같은 주소의 첫 요청 두 개가 겹쳤다 — 한쪽이 방금 보냈다.
            throw new EmailOtpThrottledException("otp.cooldown", EmailOtpStore.RESEND_COOLDOWN.toSeconds());
        }

        String subject = messages.get("email.otp.subject", mailService.brandName());
        String body = messages.get(bodyKey(purpose), code, String.valueOf(EmailOtpStore.OTP_TTL.toMinutes()));
        CompletableFuture<Void> sending = new CompletableFuture<>();
        Thread.ofVirtual().name("email-otp").start(() -> {
            try {
                mailService.send(email.trim(), subject, body);
                sending.complete(null);
            } catch (RuntimeException e) {
                log.warn("이메일 인증번호 발송 실패 - 원인={}", e.getClass().getSimpleName());
                sending.completeExceptionally(e);
            }
        });
        try {
            sending.get(SEND_WAIT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            log.warn("이메일 인증번호 발송이 {}ms 안에 끝나지 않아 먼저 응답한다", SEND_WAIT_MILLIS);
        } catch (ExecutionException e) {
            throw new EmailOtpSendFailedException();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EmailOtpSendFailedException();
        }
    }

    /** @return 가입 요청에 실을 토큰 */
    public String verifyOtp(String email, SignupPurpose purpose, String code) {
        return store.verify(email, purpose, code);
    }

    public int purgeExpired() {
        return store.purgeExpired();
    }

    public boolean isVerified(String email, SignupPurpose purpose, String token) {
        return store.isVerified(email, purpose, token);
    }

    public void consume(String email, SignupPurpose purpose, String token) {
        store.consume(email, purpose, token);
    }

    private static String bodyKey(SignupPurpose purpose) {
        return switch (purpose) {
            case CUSTOMER_SIGNUP -> "email.otp.body";
            case PARTNER_SIGNUP -> "email.otp.body.partner";
            case STAFF_SIGNUP -> "email.otp.body.staff";
        };
    }
}
