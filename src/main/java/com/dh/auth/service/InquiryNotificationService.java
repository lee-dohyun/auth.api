package com.dh.auth.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import com.dh.auth.entity.CustomerInquiry;

/**
 * 1:1 고객 문의 접수 시 운영자 알림 메일 발송기 (gateway#335).
 *
 * <p>반드시 DB 트랜잭션 바깥에서 호출해야 한다(캐논: 트랜잭션 안에서 원격 SMTP/HTTP 금지).
 * 메일 서버 장애나 설정 누락이 발생해도 예외를 던지지 않고 로그만 남긴다 — 문의 접수 자체는
 * 이미 커밋된 상태이므로 SMTP 장애가 고객 문의 접수를 실패시켜서는 안 된다.
 */
@Service
public class InquiryNotificationService {

    private static final Logger log = LoggerFactory.getLogger(InquiryNotificationService.class);

    private final JavaMailSender mailSender;
    private final String mailFrom;
    private final String brandName;
    private final String operatorEmail;
    private final boolean mailEnabled;

    public InquiryNotificationService(
            JavaMailSender mailSender,
            @Value("${app.mail-from}") String mailFrom,
            @Value("${app.brand-name}") String brandName,
            @Value("${app.inquiry.operator-email:customer-service@posselect.com}") String operatorEmail,
            @Value("${app.inquiry.mail-enabled:true}") boolean mailEnabled) {
        this.mailSender = mailSender;
        this.mailFrom = mailFrom;
        this.brandName = brandName;
        this.operatorEmail = operatorEmail;
        this.mailEnabled = mailEnabled;
    }

    public void notifyOperator(CustomerInquiry inquiry) {
        log.info("INQUIRY_CREATED id={} category={}", inquiry.getId(), inquiry.getCategory());
        if (!mailEnabled || operatorEmail == null || operatorEmail.isBlank()) {
            return;
        }
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(mailFrom);
            message.setTo(operatorEmail);
            message.setSubject("[" + brandName + "] 새 1:1 고객 문의 #" + inquiry.getId()
                    + " (" + inquiry.getCategory() + ")");
            StringBuilder body = new StringBuilder();
            body.append("새 1:1 고객 문의가 접수되었습니다.\n\n")
                    .append("문의 번호: #").append(inquiry.getId()).append('\n')
                    .append("유형: ").append(inquiry.getCategory()).append('\n');
            if (inquiry.getOrderId() != null) {
                body.append("주문 번호: #").append(inquiry.getOrderId()).append('\n');
            }
            body.append("제목: ").append(inquiry.getTitle()).append('\n')
                    .append("\n관리자 페이지(https://admin.posselect.com/inquiries)에서 확인 및 답변해 주세요.");
            message.setText(body.toString());
            mailSender.send(message);
        } catch (RuntimeException e) {
            log.warn("운영자 문의 알림 메일 발송 실패 (id={}, category={})",
                    inquiry.getId(), inquiry.getCategory(), e);
        }
    }
}
