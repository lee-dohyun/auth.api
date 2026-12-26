package com.dh.auth.repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dh.auth.entity.PartnerSignupApplication;

public interface PartnerSignupApplicationRepository extends JpaRepository<PartnerSignupApplication, Long> {

    Optional<PartnerSignupApplication> findByEmail(String email);

    Optional<PartnerSignupApplication> findByPublicId(UUID publicId);

    @Modifying
    @Query("delete from PartnerSignupApplication a where a.activatedAt is null and a.submittedAt < :cutoff")
    int deleteUnactivatedSubmittedBefore(@Param("cutoff") Instant cutoff);
}
