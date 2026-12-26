package com.dh.auth.service;

import java.time.Instant;
import java.time.ZoneId;
import java.util.NoSuchElementException;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.dh.auth.dto.InquiryDtos.CreateInquiryRequest;
import com.dh.auth.dto.InquiryDtos.InquiryResponse;
import com.dh.auth.dto.InquiryDtos.UpdateInquiryRequest;
import com.dh.auth.entity.CustomerInquiry;
import com.dh.auth.entity.InquiryStatus;
import com.dh.auth.repository.CustomerInquiryRepository;

/**
 * 1:1 고객 문의 서비스 (gateway#335).
 *
 * <p>{@link #create} 는 {@link TransactionTemplate} 으로 DB 저장을 먼저 커밋한 뒤
 * 트랜잭션 바깥에서 운영자 알림 메일을 발송한다. {@link #answer} 는 답변 저장과 같은 트랜잭션에서
 * 멱등 인앱 알림({@code INQUIRY_ANSWERED})을 생성한다.
 *
 * @author lee-dohyun
 * @since 2026-12-25
 * @see <a href="https://github.com/lee-dohyun/auth.api/issues/117">auth.api#117</a>
 */
@Service
public class InquiryService {

    private static final Logger log = LoggerFactory.getLogger(InquiryService.class);
    private static final int MAX_PAGE_SIZE = 100;
    private static final String NOTIFICATION_TYPE_ANSWERED = "INQUIRY_ANSWERED";
    private static final String NOTIFICATION_LINK_INQUIRIES = "https://customer.posselect.com/inquiries";
    private static final int MAX_NOTIFICATION_BODY_LENGTH = 1000;

    /**
     * 문의일부터 3년 보관한다(gateway#446). 근거: 전자상거래법 시행령 제6조 제1항 제4호
     * "소비자의 불만 또는 분쟁처리에 관한 기록: 3년".
     */
    private static final int RETENTION_YEARS = 3;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final CustomerInquiryRepository repository;
    private final InquiryNotificationService notificationService;
    private final NotificationService memberNotificationService;
    private final TransactionTemplate transactionTemplate;

    public InquiryService(
            CustomerInquiryRepository repository,
            InquiryNotificationService notificationService,
            NotificationService memberNotificationService,
            TransactionTemplate transactionTemplate) {
        this.repository = repository;
        this.notificationService = notificationService;
        this.memberNotificationService = memberNotificationService;
        this.transactionTemplate = transactionTemplate;
    }

    /** 이 시각 이전(같은 시각 포함)에 접수된 문의는 보관 기간이 끝났다. */
    static Instant retentionCutoff(Instant now) {
        return now.atZone(SEOUL).minusYears(RETENTION_YEARS).toInstant();
    }

    @Transactional
    public int purgeExpired(Instant now) {
        return repository.deleteCreatedAtOrBefore(retentionCutoff(now));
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

    /**
     * 본인 문의 수정({@code OPEN} 상태만 허용, gateway#463).
     * 소유자가 다르거나 없는 문의는 {@link NoSuchElementException}(404), 답변 완료 문의는
     * {@link IllegalStateException}(409)을 던진다.
     */
    @Transactional
    public InquiryResponse updateMine(String userId, Long id, UpdateInquiryRequest request) {
        CustomerInquiry inquiry = repository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new NoSuchElementException("문의를 찾을 수 없습니다."));
        if (inquiry.getStatus() != InquiryStatus.OPEN) {
            throw new IllegalStateException("답변이 완료된 문의는 수정할 수 없습니다.");
        }
        inquiry.update(
                request.category(),
                request.orderId(),
                request.title().trim(),
                request.content().trim(),
                Instant.now());
        return InquiryResponse.from(repository.save(inquiry));
    }

    /**
     * 본인 문의 삭제({@code OPEN} 상태만 허용, gateway#463).
     * 소유자가 다르거나 없는 문의는 {@link NoSuchElementException}(404), 답변 완료 문의는
     * {@link IllegalStateException}(409)을 던진다.
     */
    @Transactional
    public void deleteMine(String userId, Long id) {
        CustomerInquiry inquiry = repository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new NoSuchElementException("문의를 찾을 수 없습니다."));
        if (inquiry.getStatus() != InquiryStatus.OPEN) {
            throw new IllegalStateException("답변이 완료된 문의는 삭제할 수 없습니다.");
        }
        repository.delete(inquiry);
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

    /**
     * 관리자 답변을 저장하고 작성 회원에게 멱등 인앱 알림({@code INQUIRY_ANSWERED})을 생성한다.
     *
     * <p>재답변 시에도 {@code dedupKey = "inquiry-answered:" + id} 로 중복 알림이 생기지 않으며,
     * 로컬 회원 행이 없는 경우에도 답변 저장 자체는 실패시키지 않는다.
     *
     * @author lee-dohyun
     * @since 2026-12-25
     * @see <a href="https://github.com/lee-dohyun/auth.api/issues/117">auth.api#117</a>
     */
    @Transactional
    public Optional<CustomerInquiry> answer(Long id, String answerContent, String answeredBySub) {
        return repository.findById(id).map(inquiry -> {
            inquiry.answer(answerContent.trim(), answeredBySub, Instant.now());
            CustomerInquiry saved = repository.save(inquiry);
            String body = "'" + saved.getTitle() + "' 문의에 대한 답변이 등록되었습니다.";
            if (body.length() > MAX_NOTIFICATION_BODY_LENGTH) {
                body = body.substring(0, MAX_NOTIFICATION_BODY_LENGTH);
            }
            NotificationService.CreateResult result = memberNotificationService.create(
                    saved.getUserId(),
                    NOTIFICATION_TYPE_ANSWERED,
                    "1:1 문의 답변 등록",
                    body,
                    NOTIFICATION_LINK_INQUIRIES,
                    "inquiry-answered:" + saved.getId());
            if (result == NotificationService.CreateResult.MEMBER_NOT_FOUND) {
                log.warn("1:1 문의 답변 알림 생략: 로컬 회원 행 없음. inquiryId={}", saved.getId());
            }
            return saved;
        });
    }
}
