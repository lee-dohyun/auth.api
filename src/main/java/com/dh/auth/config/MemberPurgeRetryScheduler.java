package com.dh.auth.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.dh.auth.service.MemberWithdrawalService;

/** 끝나지 않은 탈퇴 회원의 상품 쪽 개인정보 파기를 성공할 때까지 다시 시도한다 (gateway#446). */
@Component
@ConditionalOnProperty(name = "member-purge.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class MemberPurgeRetryScheduler {

    private static final Logger log = LoggerFactory.getLogger(MemberPurgeRetryScheduler.class);

    private final MemberWithdrawalService service;

    public MemberPurgeRetryScheduler(MemberWithdrawalService service) {
        this.service = service;
    }

    @Scheduled(
            initialDelayString = "${member-purge.scheduler.delay:PT1M}",
            fixedDelayString = "${member-purge.scheduler.delay:PT1M}")
    public void retry() {
        try {
            service.retryPending();
        } catch (Exception e) {
            log.error("[탈퇴파기] 재시도 배치 실패 — 다음 주기에 다시 시도한다.", e);
        }
    }
}
