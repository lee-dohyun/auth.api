package com.dh.auth.service;

import java.time.Instant;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.dh.auth.dto.InquiryDtos.CreateInquiryRequest;
import com.dh.auth.entity.CustomerInquiry;
import com.dh.auth.entity.InquiryStatus;
import com.dh.auth.repository.CustomerInquiryRepository;

/**
 * 1:1 고객 문의 서비스 (gateway#335).
 *
 * <p>{@link #create} 는 {@link TransactionTemplate} 으로 DB 저장을 먼저 커밋한 뒤
 * 트랜잭션 바깥에서 운영자 알림 메일을 발송한다.
 */
@Service
public class InquiryService {

    private static final int MAX_PAGE_SIZE = 100;

    private final CustomerInquiryRepository repository;
    private final InquiryNotificationService notificationService;
    private final TransactionTemplate transactionTemplate;

    public InquiryService(
            CustomerInquiryRepository repository,
            InquiryNotificationService notificationService,
            TransactionTemplate transactionTemplate) {
        this.repository = repository;
        this.notificationService = notificationService;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * 문의를 저장·커밋한 뒤 트랜잭션 바깥에서 운영자 알림 메일을 발송한다.
     * 메서드 자체에 {@code @Transactional} 을 걸지 않는 것이 핵심이다.
     */
    public CustomerInquiry create(String userId, CreateInquiryRequest request) {
        CustomerInquiry saved = transactionTemplate.execute(status -> repository.save(new CustomerInquiry(
                userId,
                request.orderId(),
                request.category(),
                request.title().trim(),
                request.content().trim())));
        if (saved == null) {
            throw new IllegalStateException("고객 문의 저장 결과가 비어 있습니다");
        }
        notificationService.notifyOperator(saved);
        return saved;
    }

    @Transactional(readOnly = true)
    public Page<CustomerInquiry> listMine(String userId, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.clamp(size, 1, MAX_PAGE_SIZE);
        return repository.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(safePage, safeSize));
    }

    @Transactional(readOnly = true)
    public Optional<CustomerInquiry> getMine(String userId, Long id) {
        return repository.findByIdAndUserId(id, userId);
    }

    @Transactional(readOnly = true)
    public Page<CustomerInquiry> listForAdmin(InquiryStatus status, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.clamp(size, 1, MAX_PAGE_SIZE);
        PageRequest pageable = PageRequest.of(safePage, safeSize);
        if (status == null) {
            return repository.findAllByOrderByCreatedAtDesc(pageable);
        }
        return repository.findByStatusOrderByCreatedAtDesc(status, pageable);
    }

    @Transactional(readOnly = true)
    public Optional<CustomerInquiry> getForAdmin(Long id) {
        return repository.findById(id);
    }

    @Transactional
    public Optional<CustomerInquiry> answer(Long id, String answerContent, String answeredBySub) {
        return repository.findById(id).map(inquiry -> {
            inquiry.answer(answerContent.trim(), answeredBySub, Instant.now());
            return repository.save(inquiry);
        });
    }
}
