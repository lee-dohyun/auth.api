package com.dh.auth.service;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.dh.auth.entity.EmailVerification;
import com.dh.auth.entity.SignupPurpose;
import com.dh.auth.repository.EmailVerificationRepository;
import com.dh.auth.service.EmailOtpService.EmailOtpException;
import com.dh.auth.service.EmailOtpService.EmailOtpThrottledException;

/**
 * 이메일 인증번호의 DB 상태 변경 (auth.api#110). 메일 발송은 원격 호출이라 트랜잭션 밖에 있어야 하므로
 * {@link EmailOtpService} 와 클래스를 나눴다.
 */
@Component
class EmailOtpStore {

    static final Duration OTP_TTL = Duration.ofMinutes(10);
    static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);
    static final Duration SEND_WINDOW = Duration.ofHours(24);
    static final Duration SIGNUP_WINDOW = Duration.ofMinutes(30);
    static final int MAX_SENDS_PER_WINDOW = 10;
    static final int MAX_ATTEMPTS = 5;

    private final EmailVerificationRepository repository;
    private final SecureRandom random = new SecureRandom();

    EmailOtpStore(EmailVerificationRepository repository) {
        this.repository = repository;
    }

    /** 발송 제한을 확인하고 새 인증번호를 저장한다. */
    @Transactional
    public String issue(String email, SignupPurpose purpose) {
        String normalized = normalize(email);
        LocalDateTime now = LocalDateTime.now();
        String code = String.format("%06d", random.nextInt(1_000_000));

        EmailVerification found = repository.findForUpdate(normalized, purpose).orElse(null);
        if (found == null) {
            repository.saveAndFlush(new EmailVerification(normalized, purpose, code, now, OTP_TTL));
            return code;
        }
        Duration elapsed = Duration.between(found.getLastSentAt(), now);
        if (elapsed.compareTo(RESEND_COOLDOWN) < 0) {
            long remaining = Math.max(1L, (RESEND_COOLDOWN.minus(elapsed).toMillis() + 999) / 1000);
            throw new EmailOtpThrottledException("otp.cooldown", remaining);
        }
        if (!found.getSendWindowStartedAt().plus(SEND_WINDOW).isAfter(now)) {
            found.restartSendWindow(now);
        }
        if (found.getSendCount() >= MAX_SENDS_PER_WINDOW) {
            throw new EmailOtpThrottledException("otp.dailyLimitExceeded", null);
        }
        found.issue(code, now, OTP_TTL);
        return code;
    }

    /**
     * 인증번호를 확인하고 가입 요청에 실을 토큰을 발급한다.
     *
     * <p>{@code noRollbackFor} 가 없으면 불일치 예외가 오류 횟수 증가까지 되돌려 횟수 제한이 무력해진다.
     */
    @Transactional(noRollbackFor = EmailOtpException.class)
    public String verify(String email, SignupPurpose purpose, String submittedCode) {
        LocalDateTime now = LocalDateTime.now();
        EmailVerification found = repository.findForUpdate(normalize(email), purpose)
                .filter(v -> v.getOtpCode() != null)
                .orElseThrow(() -> new EmailOtpException("otp.notRequested"));
        if (found.getOtpExpiresAt().isBefore(now)) {
            throw new EmailOtpException("otp.expired");
        }
        if (found.getAttemptCount() >= MAX_ATTEMPTS) {
            throw new EmailOtpException("otp.attemptsExceeded");
        }
        if (!found.getOtpCode().equals(submittedCode.trim())) {
            found.incrementAttempt();
            throw new EmailOtpException("otp.mismatch");
        }
        String token = UUID.randomUUID().toString();
        found.markVerified(token, now);
        return token;
    }

    /**
     * 이 토큰이 이 주소의 최근(30분 이내) 확인 결과인가. 토큰을 소진하지 않는다 — 같은 주소로는 계정이 하나만
     * 만들어지므로 다시 써도 409 이고, 휴대폰 번호 중복 등으로 가입이 거절된 사람이 고쳐서 다시 낼 수 있어야 한다.
     */
    @Transactional(readOnly = true)
    public boolean isVerified(String email, SignupPurpose purpose, String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        return repository.findByEmailAndPurpose(normalize(email), purpose)
                .filter(v -> isValidToken(v, token))
                .isPresent();
    }

    /** {@link #isVerified} 와 같은 확인을 행을 잠근 채 한다. 호출한 쪽의 트랜잭션이 끝날 때까지 잠긴다. */
    @Transactional
    public boolean lockVerified(String email, SignupPurpose purpose, String token) {
        return repository.findForUpdate(normalize(email), purpose)
                .filter(v -> isValidToken(v, token))
                .isPresent();
    }

    /** 신청이 끝난 토큰을 소진한다. 이미 다른 값으로 바뀌었으면 그대로 둔다. */
    @Transactional
    public void consume(String email, SignupPurpose purpose, String token) {
        repository.findForUpdate(normalize(email), purpose)
                .filter(v -> token.equals(v.getVerificationToken()))
                .ifPresent(EmailVerification::consumeToken);
    }

    @Transactional
    public int purgeExpired() {
        return repository.deleteLastSentBefore(LocalDateTime.now().minus(SEND_WINDOW));
    }

    private static boolean isValidToken(EmailVerification verification, String token) {
        return token.equals(verification.getVerificationToken())
                && verification.getVerifiedAt().plus(SIGNUP_WINDOW).isAfter(LocalDateTime.now());
    }

    static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
