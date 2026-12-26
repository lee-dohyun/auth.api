package com.dh.auth.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.dh.auth.service.PartnerSignupService;

/** 승인되지 않은 채 90일이 지난 협력사 가입 신청을 매일 지운다 (gateway#433). 여러 번 돌아도 결과가 같다. */
@Component
public class PartnerSignupPurgeScheduler {

    private static final Logger log = LoggerFactory.getLogger(PartnerSignupPurgeScheduler.class);

    private final PartnerSignupService service;

    public PartnerSignupPurgeScheduler(PartnerSignupService service) {
        this.service = service;
    }

    @Scheduled(cron = "0 45 3 * * *", zone = "Asia/Seoul")
    public void purge() {
        try {
            log.info("[협력사가입파기] 승인되지 않은 신청 {}건 삭제", service.purgeExpired());
        } catch (Exception e) {
            log.error("[협력사가입파기] 실패 — 다음 날 다시 시도한다.", e);
        }
    }
}
