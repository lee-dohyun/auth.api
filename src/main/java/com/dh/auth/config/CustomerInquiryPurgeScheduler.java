package com.dh.auth.config;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.dh.auth.service.InquiryService;

/** 보관 기간(문의일부터 3년)이 지난 1:1 문의를 매일 지운다 (gateway#446). 여러 번 돌아도 결과가 같다. */
@Component
public class CustomerInquiryPurgeScheduler {

    private static final Logger log = LoggerFactory.getLogger(CustomerInquiryPurgeScheduler.class);

    private final InquiryService service;

    public CustomerInquiryPurgeScheduler(InquiryService service) {
        this.service = service;
    }

    @Scheduled(cron = "0 50 3 * * *", zone = "Asia/Seoul")
    public void purge() {
        try {
            log.info("[문의파기] 보관 기간이 지난 1:1 문의 {}건 삭제", service.purgeExpired(Instant.now()));
        } catch (Exception e) {
            log.error("[문의파기] 1:1 문의 파기 실패 — 다음 날 다시 시도한다.", e);
        }
    }
}
