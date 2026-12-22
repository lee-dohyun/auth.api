package com.dh.auth.service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.hibernate.id.uuid.UuidVersion7Strategy;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dh.auth.dto.FaqDtos.SaveFaqRequest;
import com.dh.auth.entity.Faq;
import com.dh.auth.repository.FaqRepository;

/** FAQ 조회와 관리 (gateway#417). */
@Service
public class FaqService {

    private static final Sort DISPLAY_ORDER = Sort.by("sortOrder", "id");

    private final FaqRepository repository;

    public FaqService(FaqRepository repository) {
        this.repository = repository;
    }

    /** @param created 이번 호출이 실제로 만들었으면 {@code true}, 같은 요청의 재전송이면 {@code false} */
    public record Created(Faq faq, boolean created) {
    }

    @Transactional(readOnly = true)
    public List<Faq> listPublished() {
        return repository.findByPublishedTrue(DISPLAY_ORDER);
    }

    @Transactional(readOnly = true)
    public List<Faq> listAll() {
        return repository.findAll(DISPLAY_ORDER);
    }

    /** 작성. 같은 {@code requestId} 로 다시 부르면 처음 만든 글을 그대로 돌려준다. */
    @Transactional
    public Created create(SaveFaqRequest request) {
        int inserted = repository.insertIfAbsent(
                UuidVersion7Strategy.INSTANCE.generateUuid(null),
                request.requestId(),
                request.category().name(),
                request.question().trim(),
                request.answer().trim(),
                request.sortOrder(),
                request.published(),
                Instant.now());
        Faq faq = repository.findByRequestId(request.requestId())
                .orElseThrow(() -> new IllegalStateException("FAQ 저장 결과를 찾을 수 없습니다"));
        return new Created(faq, inserted > 0);
    }

    @Transactional
    public Optional<Faq> update(UUID publicId, SaveFaqRequest request) {
        return repository.findByPublicId(publicId).map(faq -> {
            faq.update(
                    request.category(),
                    request.question().trim(),
                    request.answer().trim(),
                    request.sortOrder(),
                    request.published(),
                    Instant.now());
            return faq;
        });
    }

    /** 삭제. 이미 없으면 빈 값을 돌려준다(재호출 멱등). */
    @Transactional
    public Optional<Faq> delete(UUID publicId) {
        Optional<Faq> found = repository.findByPublicId(publicId);
        found.ifPresent(repository::delete);
        return found;
    }
}
