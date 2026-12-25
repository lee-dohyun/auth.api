package com.dh.auth.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.dh.auth.entity.MemberAddress;

public interface MemberAddressRepository extends JpaRepository<MemberAddress, Long> {

    List<MemberAddress> findByMemberIdOrderByIsDefaultDescCreatedAtDesc(Long memberId);

    Optional<MemberAddress> findByIdAndMemberId(Long id, Long memberId);

    Optional<MemberAddress> findByMemberIdAndIsDefaultTrue(Long memberId);

    /**
     * 기본 배송지 삭제 후 자동 승계할 최신 배송지 1건을 조회한다.
     *
     * <p>동일 시각에 생성된 행이 있어도 결과가 흔들리지 않도록 {@code id DESC} 로 타이브레이크한다.
     *
     * @param memberId 회원 PK
     * @return 최신 배송지(없으면 empty)
     * @author lee-dohyun
     * @since 2026-12-25
     * @see <a href="https://github.com/lee-dohyun/auth.api/issues/117">auth.api#117</a>
     */
    Optional<MemberAddress> findFirstByMemberIdOrderByCreatedAtDescIdDesc(Long memberId);

    /** 회원 파기 시 배송지(수령인명·연락처·주소)를 함께 파기한다. */
    int deleteByMemberId(Long memberId);
}
