package com.dh.auth.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.dh.auth.entity.SignupPurpose;
import com.dh.auth.entity.StaffRole;
import com.dh.auth.entity.StaffSignupApplication;
import com.dh.auth.entity.StaffSignupStatus;
import com.dh.auth.repository.StaffSignupApplicationRepository;

/** 직원 가입 신청의 DB 상태 변경. 원격 호출을 트랜잭션 밖에 두려고 {@link StaffSignupService} 와 나눴다. */
@Component
class StaffSignupStore {

    /** 계정이 만들어지지 않은 신청의 보관 기간. */
    static final Duration RETENTION = Duration.ofDays(90);
    private static final int MAX_PAGE_SIZE = 100;

    /** 상태 변경 결과. {@code changed} 가 false 면 이미 다른 상태라 그대로 뒀다. */
    record Decision(StaffSignupApplication application, boolean changed) {
    }

    private final StaffSignupApplicationRepository repository;
    private final EmailOtpStore emailOtpStore;

    StaffSignupStore(StaffSignupApplicationRepository repository, EmailOtpStore emailOtpStore) {
        this.repository = repository;
        this.emailOtpStore = emailOtpStore;
    }

    /**
     * 신청을 저장하고 토큰을 소진한다. 같은 주소로 다시 내면 같은 신청을 고친다.
     *
     * @return 이메일 확인이 없거나 만료됐으면 false
     */
    @Transactional
    public boolean submit(String email, String token, String name, String passwordHash) {
        if (!emailOtpStore.lockVerified(email, SignupPurpose.STAFF_SIGNUP, token)) {
            return false;
        }
        String normalized = EmailOtpStore.normalize(email);
        Instant now = Instant.now();
        repository.findByEmailForUpdate(normalized).ifPresentOrElse(
                found -> found.resubmit(name, passwordHash, now),
                () -> repository.save(new StaffSignupApplication(normalized, name, passwordHash, now)));
        emailOtpStore.consume(email, SignupPurpose.STAFF_SIGNUP, token);
        return true;
    }

    @Transactional(readOnly = true)
    public Page<StaffSignupApplication> list(StaffSignupStatus status, int page, int size) {
        PageRequest request = PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, MAX_PAGE_SIZE),
                Sort.by(Sort.Direction.DESC, "submittedAt", "id"));
        return status == null ? repository.findAll(request) : repository.findByStatus(status, request);
    }

    /** 심사 대기면 승인으로 바꾼다. 이미 승인됐으면 처음 정한 역할을 그대로 둔다. */
    @Transactional
    public Optional<Decision> approve(UUID publicId, Collection<StaffRole> roles) {
        return repository.findByPublicIdForUpdate(publicId).map(a -> {
            boolean pending = a.getStatus() == StaffSignupStatus.PENDING;
            if (pending) {
                a.approve(roles, Instant.now());
            }
            return new Decision(a, pending);
        });
    }

    @Transactional
    public Optional<Decision> reject(UUID publicId) {
        return repository.findByPublicIdForUpdate(publicId).map(a -> {
            boolean pending = a.getStatus() == StaffSignupStatus.PENDING;
            if (pending) {
                a.reject(Instant.now());
            }
            return new Decision(a, pending);
        });
    }

    @Transactional
    public StaffSignupApplication markProvisioned(UUID publicId) {
        StaffSignupApplication application = repository.findByPublicIdForUpdate(publicId).orElseThrow();
        if (application.getProvisionedAt() == null) {
            application.markProvisioned(Instant.now());
        }
        return application;
    }

    @Transactional
    public void cancelApproval(UUID publicId) {
        repository.findByPublicIdForUpdate(publicId)
                .filter(a -> a.getStatus() == StaffSignupStatus.APPROVED && a.getProvisionedAt() == null)
                .ifPresent(StaffSignupApplication::cancelApproval);
    }

    @Transactional
    public int purgeExpired() {
        return repository.deleteUnprovisionedSubmittedBefore(Instant.now().minus(RETENTION));
    }
}
