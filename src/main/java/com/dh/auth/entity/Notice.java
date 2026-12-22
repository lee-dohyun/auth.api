package com.dh.auth.entity;

import java.time.Instant;
import java.time.LocalDate;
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
 * 공지사항 (gateway#417). 본문은 서식 없는 일반 텍스트다.
 *
 * <p>행 생성은 {@code NoticeRepository.insertIfAbsent} 가 멱등성 키 기준으로 한다 — 그래서 공개 생성자가 없다.
 */
@Entity
@Table(name = "notices")
public class Notice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, unique = true, updatable = false, length = 36)
    private String publicId;

    @Column(name = "request_id", unique = true, updatable = false)
    private UUID requestId;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 16)
    private NoticeCategory category;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Column(name = "body", nullable = false, columnDefinition = "TEXT")
    private String body;

    @Column(name = "posted_on", nullable = false)
    private LocalDate postedOn;

    @Column(name = "published", nullable = false)
    private boolean published;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Notice() {
    }

    public void update(
            NoticeCategory category, String title, String body, LocalDate postedOn, boolean published,
            Instant now) {
        this.category = category;
        this.title = title;
        this.body = body;
        this.postedOn = postedOn;
        this.published = published;
        this.updatedAt = now;
    }

    public String getPublicId() {
        return publicId;
    }

    public NoticeCategory getCategory() {
        return category;
    }

    public String getTitle() {
        return title;
    }

    public String getBody() {
        return body;
    }

    public LocalDate getPostedOn() {
        return postedOn;
    }

    public boolean isPublished() {
        return published;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
