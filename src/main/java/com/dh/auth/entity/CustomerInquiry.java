package com.dh.auth.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 1:1 고객 문의 엔티티 (gateway#335).
 *
 * <p>소유자 식별자는 Keycloak {@code sub}({@code userId}) 만 사용한다.
 */
@Entity
@Table(name = "customer_inquiries")
public class CustomerInquiry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, length = 128)
    private String userId;

    @Column(name = "order_id")
    private Long orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 32)
    private InquiryCategory category;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private InquiryStatus status;

    @Column(name = "answer_content", columnDefinition = "TEXT")
    private String answerContent;

    @Column(name = "answered_by_sub", length = 128)
    private String answeredBySub;

    @Column(name = "answered_at")
    private Instant answeredAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CustomerInquiry() {
    }

    public CustomerInquiry(
            String userId,
            Long orderId,
            InquiryCategory category,
            String title,
            String content) {
        Instant now = Instant.now();
        this.userId = userId;
        this.orderId = orderId;
        this.category = category;
        this.title = title;
        this.content = content;
        this.status = InquiryStatus.OPEN;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void update(InquiryCategory category, Long orderId, String title, String content, Instant now) {
        this.category = category;
        this.orderId = orderId;
        this.title = title;
        this.content = content;
        this.updatedAt = now;
    }

    public void answer(String answerContent, String answeredBySub, Instant now) {
        this.status = InquiryStatus.ANSWERED;
        this.answerContent = answerContent;
        this.answeredBySub = answeredBySub;
        this.answeredAt = now;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public Long getOrderId() {
        return orderId;
    }

    public InquiryCategory getCategory() {
        return category;
    }

    public String getTitle() {
        return title;
    }

    public String getContent() {
        return content;
    }

    public InquiryStatus getStatus() {
        return status;
    }

    public String getAnswerContent() {
        return answerContent;
    }

    public String getAnsweredBySub() {
        return answeredBySub;
    }

    public Instant getAnsweredAt() {
        return answeredAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
