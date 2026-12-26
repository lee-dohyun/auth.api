package com.dh.auth.repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dh.auth.entity.StaffSignupApplication;
import com.dh.auth.entity.StaffSignupStatus;

import jakarta.persistence.LockModeType;

public interface StaffSignupApplicationRepository extends JpaRepository<StaffSignupApplication, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from StaffSignupApplication a where a.email = :email")
    Optional<StaffSignupApplication> findByEmailForUpdate(@Param("email") String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from StaffSignupApplication a where a.publicId = :publicId")
    Optional<StaffSignupApplication> findByPublicIdForUpdate(@Param("publicId") UUID publicId);

    Page<StaffSignupApplication> findByStatus(StaffSignupStatus status, Pageable pageable);

    @Modifying
    @Query("delete from StaffSignupApplication a where a.provisionedAt is null and a.submittedAt < :cutoff")
    int deleteUnprovisionedSubmittedBefore(@Param("cutoff") Instant cutoff);
}
