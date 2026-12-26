package com.dh.auth.repository;

import java.time.Instant;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dh.auth.entity.CustomerInquiry;
import com.dh.auth.entity.InquiryStatus;

public interface CustomerInquiryRepository extends JpaRepository<CustomerInquiry, Long> {

    Page<CustomerInquiry> findByUserIdOrderByCreatedAtDesc(String userId, Pageable pageable);

    Optional<CustomerInquiry> findByIdAndUserId(Long id, String userId);

    /** 문의일이 {@code cutoff} 이전(같은 시각 포함)인 문의를 지운다(gateway#446). */
    @Modifying
    @Query("DELETE FROM CustomerInquiry i WHERE i.createdAt <= :cutoff")
    int deleteCreatedAtOrBefore(@Param("cutoff") Instant cutoff);

    @Modifying
    @Query("DELETE FROM CustomerInquiry i WHERE i.userId = :userId AND i.createdAt <= :cutoff")
    int deleteByUserIdCreatedAtOrBefore(@Param("userId") String userId, @Param("cutoff") Instant cutoff);

    Page<CustomerInquiry> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<CustomerInquiry> findByStatusOrderByCreatedAtDesc(InquiryStatus status, Pageable pageable);
}
