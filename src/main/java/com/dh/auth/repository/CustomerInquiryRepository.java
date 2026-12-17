package com.dh.auth.repository;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.dh.auth.entity.CustomerInquiry;
import com.dh.auth.entity.InquiryStatus;

public interface CustomerInquiryRepository extends JpaRepository<CustomerInquiry, Long> {

    Page<CustomerInquiry> findByUserIdOrderByCreatedAtDesc(String userId, Pageable pageable);

    Optional<CustomerInquiry> findByIdAndUserId(Long id, String userId);

    Page<CustomerInquiry> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<CustomerInquiry> findByStatusOrderByCreatedAtDesc(InquiryStatus status, Pageable pageable);
}
