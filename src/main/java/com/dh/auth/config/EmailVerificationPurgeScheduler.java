package com.dh.auth.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.dh.auth.service.EmailOtpService;

/** 마지막 발송에서 하루가 지난 이메일 인증 기록을 매일 지운다 (auth.api#110). 여러 번 돌아도 결과가 같다. */
@Component
public class EmailVerificationPurgeScheduler {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationPurgeScheduler.class);

    private final EmailOtpService service;

    public EmailVerificationPurgeScheduler(EmailOtpService service) {
        this.service = service;
    }

    @Scheduled(cron = "0 40 3 * * *", zone = "Asia/Seoul")
    public void purge() {
        try {
            log.info("[이메일인증파기] 하루 지난 인증 기록 {}건 삭제", service.purgeExpired());
        } catch (Exception e) {
            log.error("[이메일인증파기] 실패 — 다음 날 다시 시도한다.", e);
        }
    }
}
