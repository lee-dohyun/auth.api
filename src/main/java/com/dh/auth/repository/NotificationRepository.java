package com.dh.auth.repository;

import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dh.auth.entity.Notification;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    /**
     * 알림 목록 페이지 조회(최신순). PostgreSQL 에서 미지정 타입의 {@code IS NULL} 바인드 오류를 피하려고
     * {@code unreadOnly}/{@code type} 조합별로 쿼리를 분리한다(gateway#463).
     */
    Page<Notification> findByMemberIdOrderByCreatedAtDescIdDesc(Long memberId, Pageable pageable);

    Page<Notification> findByMemberIdAndReadAtIsNullOrderByCreatedAtDescIdDesc(Long memberId, Pageable pageable);

    Page<Notification> findByMemberIdAndTypeOrderByCreatedAtDescIdDesc(Long memberId, String type, Pageable pageable);

    Page<Notification> findByMemberIdAndTypeAndReadAtIsNullOrderByCreatedAtDescIdDesc(
            Long memberId, String type, Pageable pageable);

    long countByMemberIdAndReadAtIsNull(Long memberId);

    boolean existsByMemberIdAndDedupKey(Long memberId, String dedupKey);

    /**
     * 읽음 처리. 조건에 member_id 를 같이 건다 — 남의 알림 id 를 넣어도 0건이 되어 소유자 검사가
     * 조회와 갱신 사이에서 벌어질 틈이 없다. 이미 읽은 알림은 read_at 을 덮어쓰지 않는다(재호출 멱등).
     */
    @Modifying
    @Query("update Notification n set n.readAt = :now "
            + "where n.publicId = :publicId and n.memberId = :memberId and n.readAt is null")
    int markRead(@Param("publicId") UUID publicId, @Param("memberId") Long memberId, @Param("now") LocalDateTime now);

    boolean existsByPublicIdAndMemberId(UUID publicId, Long memberId);

    @Modifying
    @Query("update Notification n set n.readAt = :now where n.memberId = :memberId and n.readAt is null")
    int markAllRead(@Param("memberId") Long memberId, @Param("now") LocalDateTime now);

    /** 내 알림 단건 삭제. 소유자 조건을 DELETE 문에 직접 걸어 타인 알림은 0건 반환(404). */
    @Modifying
    int deleteByPublicIdAndMemberId(UUID publicId, Long memberId);

    /** 이미 읽은 알림({@code read_at IS NOT NULL})만 일괄 삭제한다. 안 읽은 알림은 유지한다. */
    @Modifying
    int deleteByMemberIdAndReadAtIsNotNull(Long memberId);
}
