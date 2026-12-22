package com.dh.auth.config;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.dh.auth.service.BusinessInquiryService;

/**
 * 보유 기간(처리 완료 후 1년)이 지난 입점·광고 문의를 매일 지운다 (gateway#412).
 *
 * <p>하루 한 번이라 파기는 만료 뒤 최대 하루 늦을 수 있다. 여러 번 돌아도 결과가 같다.
 */
@Component
public class BusinessInquiryPurgeScheduler {

    private static final Logger log = LoggerFactory.getLogger(BusinessInquiryPurgeScheduler.class);

    private final BusinessInquiryService service;

    public BusinessInquiryPurgeScheduler(BusinessInquiryService service) {
        this.service = service;
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Seoul")
    public void purge() {
        try {
            log.info("[문의파기] 보유 기간이 지난 입점·광고 문의 {}건 삭제", service.purgeExpired(Instant.now()));
        } catch (Exception e) {
            log.error("[문의파기] 실패 — 다음 날 다시 시도한다.", e);
        }
    }
}
