package com.dh.auth.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dh.auth.entity.Faq;

public interface FaqRepository extends JpaRepository<Faq, Long> {

    /** 같은 request_id 가 이미 있으면 아무것도 하지 않고 0 을 돌려준다. 다른 제약 위반은 그대로 예외가 된다. */
    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO faqs
                (public_id, request_id, category, question, answer, sort_order, published, created_at, updated_at)
            VALUES (:publicId, :requestId, :category, :question, :answer, :sortOrder, :published, :now, :now)
            ON CONFLICT (request_id) DO NOTHING
            """)
    int insertIfAbsent(
            @Param("publicId") UUID publicId,
            @Param("requestId") UUID requestId,
            @Param("category") String category,
            @Param("question") String question,
            @Param("answer") String answer,
            @Param("sortOrder") int sortOrder,
            @Param("published") boolean published,
            @Param("now") Instant now);

    List<Faq> findByPublishedTrue(Sort sort);

    Optional<Faq> findByRequestId(UUID requestId);

    Optional<Faq> findByPublicId(UUID publicId);
}
