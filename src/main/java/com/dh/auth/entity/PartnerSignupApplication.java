package com.dh.auth.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 협력사 가입 신청의 로그인 정보 (gateway#433). 승인 전에는 Keycloak 계정이 없고 여기에 비밀번호 해시만 있다.
 * 심사 상태와 사업자 정보의 원본은 product.api 의 판매자다.
 */
@Entity
@Table(name = "partner_signup_applications")
public class PartnerSignupApplication {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, unique = true, updatable = false)
    private UUID publicId;

    @Column(name = "email", nullable = false, unique = true, updatable = false, length = 254)
    private String email;

    @Column(name = "password_hash", length = 200)
    private String passwordHash;

    @Column(name = "privacy_consented_at", nullable = false)
    private Instant privacyConsentedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "submitted_at", nullable = false)
    private Instant submittedAt;

    @Column(name = "activated_at")
    private Instant activatedAt;

    protected PartnerSignupApplication() {
    }

    public PartnerSignupApplication(String email, String passwordHash, Instant now) {
        this.publicId = UUID.randomUUID();
        this.email = email;
        this.createdAt = now;
        resubmit(passwordHash, now);
    }

    /** 다시 낸 신청으로 비밀번호를 바꾼다. 이미 계정이 만들어졌으면 아무것도 바꾸지 않는다. */
    public final void resubmit(String newPasswordHash, Instant now) {
        if (activatedAt != null) {
            return;
        }
        this.passwordHash = newPasswordHash;
        this.privacyConsentedAt = now;
        this.submittedAt = now;
    }

    /** 계정을 만들었다 — 비밀번호 해시는 Keycloak 에만 남긴다. */
    public void markActivated(Instant now) {
        this.activatedAt = now;
        this.passwordHash = null;
    }

    public UUID getPublicId() {
        return publicId;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public Instant getActivatedAt() {
        return activatedAt;
    }
}
