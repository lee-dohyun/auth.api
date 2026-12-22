package com.dh.auth.repository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dh.auth.entity.Notice;

public interface NoticeRepository extends JpaRepository<Notice, Long> {

    /** 같은 request_id 가 이미 있으면 아무것도 하지 않고 0 을 돌려준다. 다른 제약 위반은 그대로 예외가 된다. */
    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO notices
                (public_id, request_id, category, title, body, posted_on, published, created_at, updated_at)
            VALUES (:publicId, :requestId, :category, :title, :body, :postedOn, :published, :now, :now)
            ON CONFLICT (request_id) DO NOTHING
            """)
    int insertIfAbsent(
            @Param("publicId") String publicId,
            @Param("requestId") UUID requestId,
            @Param("category") String category,
            @Param("title") String title,
            @Param("body") String body,
            @Param("postedOn") LocalDate postedOn,
            @Param("published") boolean published,
            @Param("now") Instant now);

    List<Notice> findByPublishedTrue(Sort sort);

    Optional<Notice> findByPublicIdAndPublishedTrue(String publicId);

    Optional<Notice> findByRequestId(UUID requestId);

    Optional<Notice> findByPublicId(String publicId);
}
