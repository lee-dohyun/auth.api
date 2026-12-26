package com.dh.auth.entity;

import java.time.Duration;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 가입 이메일 인증번호의 발송·확인 상태 (auth.api#110). 주소와 용도마다 한 행이고 하루 뒤 파기된다. */
@Entity
@Table(name = "email_verifications")
public class EmailVerification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "email", nullable = false, length = 254)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, length = 20)
    private SignupPurpose purpose;

    @Column(name = "otp_code", length = 6)
    private String otpCode;

    @Column(name = "otp_expires_at", nullable = false)
    private LocalDateTime otpExpiresAt;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "last_sent_at", nullable = false)
    private LocalDateTime lastSentAt;

    @Column(name = "send_count", nullable = false)
    private int sendCount;

    @Column(name = "send_window_started_at", nullable = false)
    private LocalDateTime sendWindowStartedAt;

    @Column(name = "verification_token", length = 36)
    private String verificationToken;

    @Column(name = "verified_at")
    private LocalDateTime verifiedAt;

    protected EmailVerification() {
    }

    public EmailVerification(String email, SignupPurpose purpose, String otpCode, LocalDateTime now, Duration ttl) {
        this.email = email;
        this.purpose = purpose;
        this.sendWindowStartedAt = now;
        issue(otpCode, now, ttl);
    }

    /**
     * 새 인증번호를 발급한다. 이미 확인을 마친 토큰은 건드리지 않는다 — 남이 같은 주소로 재발송을 눌러
     * 가입 중인 사람의 인증을 무효로 만들 수 있기 때문이다.
     */
    public void issue(String newCode, LocalDateTime now, Duration ttl) {
        this.otpCode = newCode;
        this.otpExpiresAt = now.plus(ttl);
        this.attemptCount = 0;
        this.lastSentAt = now;
        this.sendCount++;
    }

    public void restartSendWindow(LocalDateTime now) {
        this.sendWindowStartedAt = now;
        this.sendCount = 0;
    }

    public void incrementAttempt() {
        this.attemptCount++;
    }

    /** 확인 성공 — 인증번호는 다시 못 쓰게 지운다. */
    public void markVerified(String token, LocalDateTime now) {
        this.otpCode = null;
        this.verificationToken = token;
        this.verifiedAt = now;
    }

    /** 토큰을 소진한다 — 같은 확인으로 신청을 두 번 낼 수 없게 한다. */
    public void consumeToken() {
        this.verificationToken = null;
        this.verifiedAt = null;
    }

    public String getEmail() {
        return email;
    }

    public String getOtpCode() {
        return otpCode;
    }

    public LocalDateTime getOtpExpiresAt() {
        return otpExpiresAt;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public LocalDateTime getLastSentAt() {
        return lastSentAt;
    }

    public int getSendCount() {
        return sendCount;
    }

    public LocalDateTime getSendWindowStartedAt() {
        return sendWindowStartedAt;
    }

    public String getVerificationToken() {
        return verificationToken;
    }

    public LocalDateTime getVerifiedAt() {
        return verifiedAt;
    }
}
