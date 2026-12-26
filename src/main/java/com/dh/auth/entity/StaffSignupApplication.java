package com.dh.auth.entity;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 관리자 화면 직원 가입 신청 (gateway#434). 승인 전에는 Keycloak 계정이 없다. */
@Entity
@Table(name = "staff_signup_applications")
public class StaffSignupApplication {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, unique = true, updatable = false)
    private UUID publicId;

    @Column(name = "email", nullable = false, unique = true, updatable = false, length = 254)
    private String email;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "password_hash", length = 200)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private StaffSignupStatus status;

    @Column(name = "granted_roles", length = 255)
    private String grantedRoles;

    @Column(name = "privacy_consented_at", nullable = false)
    private Instant privacyConsentedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "submitted_at", nullable = false)
    private Instant submittedAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "provisioned_at")
    private Instant provisionedAt;

    protected StaffSignupApplication() {
    }

    public StaffSignupApplication(String email, String name, String passwordHash, Instant now) {
        this.publicId = UUID.randomUUID();
        this.email = email;
        this.createdAt = now;
        this.status = StaffSignupStatus.PENDING;
        resubmit(name, passwordHash, now);
    }

    /** 다시 낸 신청으로 바꾸고 심사 대기로 돌린다. 이미 승인됐으면 아무것도 바꾸지 않는다. */
    public final void resubmit(String newName, String newPasswordHash, Instant now) {
        if (status == StaffSignupStatus.APPROVED) {
            return;
        }
        this.status = StaffSignupStatus.PENDING;
        this.name = newName;
        this.passwordHash = newPasswordHash;
        this.privacyConsentedAt = now;
        this.submittedAt = now;
        this.decidedAt = null;
    }

    public void approve(Collection<StaffRole> roles, Instant now) {
        this.status = StaffSignupStatus.APPROVED;
        this.grantedRoles = roles.stream().sorted().distinct().map(Enum::name).collect(Collectors.joining(","));
        this.decidedAt = now;
    }

    /** 계정을 만들지 못한 승인을 되돌린다. */
    public void cancelApproval() {
        this.status = StaffSignupStatus.PENDING;
        this.grantedRoles = null;
        this.decidedAt = null;
    }

    /** 반려한 신청의 비밀번호는 쓸 일이 없으므로 바로 지운다. */
    public void reject(Instant now) {
        this.status = StaffSignupStatus.REJECTED;
        this.passwordHash = null;
        this.decidedAt = now;
    }

    /** 계정과 역할을 만들었다 — 비밀번호 해시는 Keycloak 에만 남긴다. */
    public void markProvisioned(Instant now) {
        this.provisionedAt = now;
        this.passwordHash = null;
    }

    public UUID getPublicId() {
        return publicId;
    }

    public String getEmail() {
        return email;
    }

    public String getName() {
        return name;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public StaffSignupStatus getStatus() {
        return status;
    }

    public List<String> getGrantedRoles() {
        return grantedRoles == null ? List.of() : Arrays.asList(grantedRoles.split(","));
    }

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    public Instant getProvisionedAt() {
        return provisionedAt;
    }
}
