package com.dh.auth.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.dh.auth.entity.PartnerSignupApplication;
import com.dh.auth.entity.SignupPurpose;
import com.dh.auth.repository.PartnerSignupApplicationRepository;

/** 협력사 가입 신청의 DB 상태 변경. 원격 호출을 트랜잭션 밖에 두려고 {@link PartnerSignupService} 와 나눴다. */
@Component
class PartnerSignupStore {

    /** 계정이 만들어지지 않은 신청의 비밀번호 해시 보관 기간. */
    static final Duration RETENTION = Duration.ofDays(90);

    private final PartnerSignupApplicationRepository repository;
    private final EmailOtpStore emailOtpStore;

    PartnerSignupStore(PartnerSignupApplicationRepository repository, EmailOtpStore emailOtpStore) {
        this.repository = repository;
        this.emailOtpStore = emailOtpStore;
    }

    /**
     * 신청을 저장한다. 같은 주소로 다시 내면 같은 신청을 고친다. 인증 기록 행을 잠근 채 처리하므로 같은 주소의
     * 신청이 동시에 와도 한 줄로 선다.
     *
     * @return 신청 번호. 이메일 확인이 없거나 만료됐으면 empty
     */
    @Transactional
    public Optional<UUID> submit(String email, String token, String passwordHash) {
        if (!emailOtpStore.lockVerified(email, SignupPurpose.PARTNER_SIGNUP, token)) {
            return Optional.empty();
        }
        String normalized = EmailOtpStore.normalize(email);
        Instant now = Instant.now();
        PartnerSignupApplication application = repository.findByEmail(normalized).orElse(null);
        if (application == null) {
            application = repository.save(new PartnerSignupApplication(normalized, passwordHash, now));
        } else {
            application.resubmit(passwordHash, now);
        }
        return Optional.of(application.getPublicId());
    }

    @Transactional(readOnly = true)
    public Optional<PartnerSignupApplication> find(UUID publicId) {
        return repository.findByPublicId(publicId);
    }

    @Transactional
    public void markActivated(UUID publicId) {
        repository.findByPublicId(publicId).ifPresent(a -> a.markActivated(Instant.now()));
    }

    @Transactional
    public int purgeExpired() {
        return repository.deleteUnactivatedSubmittedBefore(Instant.now().minus(RETENTION));
    }
}
