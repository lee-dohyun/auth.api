package com.dh.auth.service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.hibernate.id.uuid.UuidVersion7Strategy;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dh.auth.dto.NoticeDtos.SaveNoticeRequest;
import com.dh.auth.entity.Notice;
import com.dh.auth.repository.NoticeRepository;

/** 공지 조회와 관리 (gateway#417). */
@Service
public class NoticeService {

    private static final Sort DISPLAY_ORDER = Sort.by(Sort.Direction.DESC, "postedOn", "id");

    private final NoticeRepository repository;

    public NoticeService(NoticeRepository repository) {
        this.repository = repository;
    }

    /** @param created 이번 호출이 실제로 만들었으면 {@code true}, 같은 요청의 재전송이면 {@code false} */
    public record Created(Notice notice, boolean created) {
    }

    @Transactional(readOnly = true)
    public List<Notice> listPublished() {
        return repository.findByPublishedTrue(DISPLAY_ORDER);
    }

    @Transactional(readOnly = true)
    public Optional<Notice> findPublished(String publicId) {
        return repository.findByPublicIdAndPublishedTrue(publicId);
    }

    @Transactional(readOnly = true)
    public List<Notice> listAll() {
        return repository.findAll(DISPLAY_ORDER);
    }

    /** 작성. 같은 {@code requestId} 로 다시 부르면 처음 만든 글을 그대로 돌려준다. */
    @Transactional
    public Created create(SaveNoticeRequest request) {
        int inserted = repository.insertIfAbsent(
                UuidVersion7Strategy.INSTANCE.generateUuid(null).toString(),
                request.requestId(),
                request.category().name(),
                request.title().trim(),
                request.body().trim(),
                request.postedOn(),
                request.published(),
                Instant.now());
        Notice notice = repository.findByRequestId(request.requestId())
                .orElseThrow(() -> new IllegalStateException("공지 저장 결과를 찾을 수 없습니다"));
        return new Created(notice, inserted > 0);
    }

    @Transactional
    public Optional<Notice> update(String publicId, SaveNoticeRequest request) {
        return repository.findByPublicId(publicId).map(notice -> {
            notice.update(
                    request.category(),
                    request.title().trim(),
                    request.body().trim(),
                    request.postedOn(),
                    request.published(),
                    Instant.now());
            return notice;
        });
    }

    /** 삭제. 이미 없으면 빈 값을 돌려준다(재호출 멱등). */
    @Transactional
    public Optional<Notice> delete(String publicId) {
        Optional<Notice> found = repository.findByPublicId(publicId);
        found.ifPresent(repository::delete);
        return found;
    }
}
