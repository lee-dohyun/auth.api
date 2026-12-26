package com.dh.auth.repository;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dh.auth.entity.EmailVerification;
import com.dh.auth.entity.SignupPurpose;

import jakarta.persistence.LockModeType;

public interface EmailVerificationRepository extends JpaRepository<EmailVerification, Long> {

    Optional<EmailVerification> findByEmailAndPurpose(String email, SignupPurpose purpose);

    /** 행을 잠그고 읽는다 — 동시에 여러 번 시도해 오류 횟수·발송 횟수 제한을 넘기는 것을 막는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from EmailVerification e where e.email = :email and e.purpose = :purpose")
    Optional<EmailVerification> findForUpdate(
            @Param("email") String email, @Param("purpose") SignupPurpose purpose);

    @Modifying
    @Query("delete from EmailVerification e where e.lastSentAt < :cutoff")
    int deleteLastSentBefore(@Param("cutoff") LocalDateTime cutoff);
}
