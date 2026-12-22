package com.dh.auth.repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dh.auth.entity.BusinessInquiry;

public interface BusinessInquiryRepository
        extends JpaRepository<BusinessInquiry, Long>, JpaSpecificationExecutor<BusinessInquiry> {

    /**
     * 같은 request_id 가 이미 있으면 아무것도 하지 않는다. 동시에 두 번 들어와도 한 행만 생기고,
     * 다른 제약 위반(CHECK·NOT NULL)은 중복으로 삼키지 않고 그대로 예외가 된다.
     * 동의한 요청만 여기까지 오므로 접수 시각이 곧 개인정보 동의 시각이다.
     */
    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO business_inquiries
                (public_id, request_id, type, company_name, contact_name, phone, email, content,
                 status, privacy_consented_at, created_at, updated_at)
            VALUES (:publicId, :requestId, :type, :companyName, :contactName, :phone, :email, :content,
                 'RECEIVED', :now, :now, :now)
            ON CONFLICT (request_id) DO NOTHING
            """)
    int insertIfAbsent(
            @Param("publicId") UUID publicId,
            @Param("requestId") UUID requestId,
            @Param("type") String type,
            @Param("companyName") String companyName,
            @Param("contactName") String contactName,
            @Param("phone") String phone,
            @Param("email") String email,
            @Param("content") String content,
            @Param("now") Instant now);

    /** 완료 상태이고 완료 시각이 {@code cutoff} 이전(같은 시각 포함)인 문의만 지운다. */
    @Modifying
    @Query("""
            DELETE FROM BusinessInquiry b
            WHERE b.status = com.dh.auth.entity.BusinessInquiryStatus.COMPLETED AND b.completedAt <= :cutoff
            """)
    int deleteCompletedAtOrBefore(@Param("cutoff") Instant cutoff);

    Optional<BusinessInquiry> findByRequestId(UUID requestId);

    Optional<BusinessInquiry> findByPublicId(UUID publicId);
}
