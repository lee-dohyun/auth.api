package com.dh.auth.service;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

import org.hibernate.id.uuid.UuidVersion7Strategy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dh.auth.dto.BusinessInquiryDtos.CreateBusinessInquiryRequest;
import com.dh.auth.entity.BusinessInquiry;
import com.dh.auth.entity.BusinessInquiryStatus;
import com.dh.auth.entity.BusinessInquiryType;
import com.dh.auth.repository.BusinessInquiryRepository;

/** 사업 문의(입점·광고) 접수와 처리 상태 관리 (gateway#412). */
@Service
public class BusinessInquiryService {

    private static final int MAX_PAGE_SIZE = 100;
    /** 개인정보처리방침에 적은 보유 기간: 처리 완료 후 1년. 바꾸려면 처리방침과 폼 안내문도 같이 바꾼다. */
    private static final int RETENTION_YEARS = 1;
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final BusinessInquiryRepository repository;

    public BusinessInquiryService(BusinessInquiryRepository repository) {
        this.repository = repository;
    }

    public record StatusChange(BusinessInquiry inquiry, BusinessInquiryStatus previous) {

        public boolean changed() {
            return inquiry.getStatus() != previous;
        }
    }

    /** 접수. 같은 {@code requestId} 로 다시 부르면 처음 접수된 문의를 그대로 돌려준다. */
    @Transactional
    public BusinessInquiry create(CreateBusinessInquiryRequest request) {
        repository.insertIfAbsent(
                UuidVersion7Strategy.INSTANCE.generateUuid(null),
                request.requestId(),
                request.type().name(),
                request.companyName().trim(),
                request.contactName().trim(),
                request.phone().trim(),
                request.email().trim(),
                request.content().trim(),
                Instant.now());
        return repository.findByRequestId(request.requestId())
                .orElseThrow(() -> new IllegalStateException("사업 문의 저장 결과를 찾을 수 없습니다"));
    }

    @Transactional(readOnly = true)
    public Page<BusinessInquiry> listForAdmin(
            BusinessInquiryType type, BusinessInquiryStatus status, int page, int size) {
        Specification<BusinessInquiry> filter = (root, query, cb) -> {
            var where = cb.conjunction();
            if (type != null) {
                where = cb.and(where, cb.equal(root.get("type"), type));
            }
            if (status != null) {
                where = cb.and(where, cb.equal(root.get("status"), status));
            }
            return where;
        };
        return repository.findAll(filter, PageRequest.of(
                Math.max(page, 0),
                Math.clamp(size, 1, MAX_PAGE_SIZE),
                Sort.by(Sort.Direction.DESC, "createdAt", "id")));
    }

    /** 상태 변경. 이미 그 상태면 아무것도 바꾸지 않는다(재호출 멱등). */
    @Transactional
    public Optional<StatusChange> changeStatus(UUID publicId, BusinessInquiryStatus next) {
        return repository.findByPublicId(publicId).map(inquiry -> {
            BusinessInquiryStatus previous = inquiry.getStatus();
            if (previous != next) {
                inquiry.changeStatus(next, Instant.now());
            }
            return new StatusChange(inquiry, previous);
        });
    }

    /** 처리 완료 후 1년이 지난 문의를 지운다. 완료되지 않은 문의는 오래돼도 지우지 않는다. */
    @Transactional
    public int purgeExpired(Instant now) {
        return repository.deleteCompletedAtOrBefore(now.atZone(KST).minusYears(RETENTION_YEARS).toInstant());
    }
}
