package com.dh.auth.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dh.auth.entity.Member;
import com.dh.auth.entity.MemberGrade;

public interface MemberRepository extends JpaRepository<Member, Long> {

    Optional<Member> findByKeycloakUserId(String keycloakUserId);

    boolean existsByCurrentPhoneNumber(String currentPhoneNumber);

    /** 휴대폰 번호 기반 아이디 찾기(gateway#463). 입력은 E.164 정규형이어야 한다. */
    Optional<Member> findByCurrentPhoneNumber(String currentPhoneNumber);

    /**
     * 회원의 현재 등급만 바로 읽는다. {@code currentGrade} 가 LAZY 라 {@link #findByKeycloakUserId}
     * 로 받은 뒤 트랜잭션 밖(컨트롤러)에서 등급을 건드리면 LazyInitializationException 이 난다
     * ({@code open-in-view: false}).
     */
    @Query("select m.currentGrade from Member m where m.keycloakUserId = :keycloakUserId")
    Optional<MemberGrade> findCurrentGradeByKeycloakUserId(@Param("keycloakUserId") String keycloakUserId);

    /**
     * 관리자 회원 목록 등에서 {@code currentGrade} 까지 한 번에 가져온다(N+1 및
     * {@code open-in-view: false} 환경의 {@code LazyInitializationException} 방지).
     */
    @Query("select m from Member m left join fetch m.currentGrade where m.keycloakUserId in :keycloakUserIds")
    List<Member> findAllByKeycloakUserIdInWithGrade(@Param("keycloakUserIds") Collection<String> keycloakUserIds);

}
