package com.dh.auth.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 비로그인 방문자가 남긴 입점·광고 문의 (gateway#412). 회원의 1:1 문의({@link CustomerInquiry})와 별개다.
 *
 * <p>행 생성은 {@code BusinessInquiryRepository.insertIfAbsent} 가 멱등성 키 기준으로 한다 —
 * 그래서 공개 생성자가 없다.
 */
@Entity
@Table(name = "business_inquiries")
public class BusinessInquiry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, unique = true, updatable = false)
    private UUID publicId;

    @Column(name = "request_id", nullable = false, unique = true, updatable = false)
    private UUID requestId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 16)
    private BusinessInquiryType type;

    @Column(name = "company_name", nullable = false, length = 100)
    private String companyName;

    @Column(name = "contact_name", nullable = false, length = 50)
    private String contactName;

    @Column(name = "phone", nullable = false, length = 20)
    private String phone;

    @Column(name = "email", nullable = false, length = 254)
    private String email;

    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private BusinessInquiryStatus status;

    /** 개인정보 수집·이용에 동의한 시각. 동의 절차가 생기기 전 문의는 {@code null} 이다. */
    @Column(name = "privacy_consented_at", updatable = false)
    private Instant privacyConsentedAt;

    /** 처리 완료 시각. 완료 상태가 아니면 {@code null}. 이 시각부터 1년 뒤에 지운다. */
    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected BusinessInquiry() {
    }

    public void changeStatus(BusinessInquiryStatus next, Instant now) {
        this.status = next;
        this.completedAt = next == BusinessInquiryStatus.COMPLETED ? now : null;
        this.updatedAt = now;
    }

    public UUID getPublicId() {
        return publicId;
    }

    public BusinessInquiryType getType() {
        return type;
    }

    public String getCompanyName() {
        return companyName;
    }

    public String getContactName() {
        return contactName;
    }

    public String getPhone() {
        return phone;
    }

    public String getEmail() {
        return email;
    }

    public String getContent() {
        return content;
    }

    public BusinessInquiryStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
