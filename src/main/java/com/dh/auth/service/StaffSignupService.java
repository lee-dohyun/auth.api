package com.dh.auth.service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;

import com.dh.auth.dto.StaffSignupDtos.StaffSignupRequest;
import com.dh.auth.entity.SignupPurpose;
import com.dh.auth.entity.StaffRole;
import com.dh.auth.entity.StaffSignupApplication;
import com.dh.auth.entity.StaffSignupStatus;
import com.dh.auth.security.PasswordHash;
import com.dh.auth.security.RealmAccountProvisioner;
import com.dh.auth.security.RealmAccountProvisioner.Account;

/**
 * 관리자 화면 직원 가입 (gateway#434). 협력사 가입({@link PartnerSignupService})과 같이 신청 때는 Keycloak 을 보지
 * 않는다 — 가입 여부가 응답으로 새지 않고, 승인 전에는 로그인할 계정이 없다.
 */
@Service
public class StaffSignupService {

    /** 이 신청으로 만든 계정이라는 표시. 계정만 만들고 역할을 못 준 채 끊겼을 때 이어서 한다. */
    private static final String APPLICATION_ATTRIBUTE = "signup_application_id";

    public enum Outcome {
        DONE,
        /** 이미 같은 상태다. */
        UNCHANGED,
        /** 다른 결정이 먼저 내려졌다. */
        ALREADY_DECIDED,
        /** 같은 이메일의 다른 계정이 이미 있다. */
        EMAIL_IN_USE
    }

    public record Result(Outcome outcome, StaffSignupApplication application) {
    }

    private final StaffSignupStore store;
    private final EmailOtpService emailOtpService;
    private final RealmAccountProvisioner accountProvisioner;

    public StaffSignupService(StaffSignupStore store, EmailOtpService emailOtpService,
            RealmAccountProvisioner staffAccountProvisioner) {
        this.store = store;
        this.emailOtpService = emailOtpService;
        this.accountProvisioner = staffAccountProvisioner;
    }

    /** @return 이메일 확인이 없거나 만료됐으면 false */
    public boolean apply(StaffSignupRequest request) {
        String email = EmailOtpStore.normalize(request.email());
        String token = request.emailVerificationToken();
        // 비밀번호 해시는 일부러 무겁다. 인증 없이 불러 CPU 를 태우지 못하게 먼저 거른다.
        if (!emailOtpService.isVerified(email, SignupPurpose.STAFF_SIGNUP, token)) {
            return false;
        }
        PasswordHash hash = PasswordHash.create(email, request.password());
        return store.submit(email, token, request.name().trim(), hash.serialize());
    }

    public Page<StaffSignupApplication> list(StaffSignupStatus status, int page, int size) {
        return store.list(status, page, size);
    }

    /**
     * 승인하고 계정과 역할을 만든다. 결정을 먼저 저장하므로 Keycloak 이 실패해도 다시 부르면 이어진다.
     * 이때 역할은 처음 승인한 값을 쓴다.
     */
    public Optional<Result> approve(UUID publicId, Set<StaffRole> roles) {
        return store.approve(publicId, roles).map(decision -> {
            StaffSignupApplication application = decision.application();
            if (application.getStatus() != StaffSignupStatus.APPROVED) {
                return new Result(Outcome.ALREADY_DECIDED, application);
            }
            if (application.getProvisionedAt() != null) {
                return new Result(Outcome.UNCHANGED, application);
            }
            if (!provision(application)) {
                store.cancelApproval(publicId);
                return new Result(Outcome.EMAIL_IN_USE, application);
            }
            return new Result(Outcome.DONE, store.markProvisioned(publicId));
        });
    }

    public Optional<Result> reject(UUID publicId) {
        return store.reject(publicId).map(decision -> {
            Outcome outcome = decision.application().getStatus() != StaffSignupStatus.REJECTED
                    ? Outcome.ALREADY_DECIDED
                    : decision.changed() ? Outcome.DONE : Outcome.UNCHANGED;
            return new Result(outcome, decision.application());
        });
    }

    public int purgeExpired() {
        return store.purgeExpired();
    }

    /** @return 같은 이메일의 다른 계정이 이미 있으면 false */
    private boolean provision(StaffSignupApplication application) {
        String email = application.getEmail();
        String applicationId = application.getPublicId().toString();
        accountProvisioner.createAccount(email, application.getName(),
                Map.of(APPLICATION_ATTRIBUTE, List.of(applicationId)),
                PasswordHash.parse(application.getPasswordHash()));
        Optional<Account> account = accountProvisioner.findByUsername(email)
                .filter(a -> a.attributes().getOrDefault(APPLICATION_ATTRIBUTE, List.of()).contains(applicationId));
        account.ifPresent(a -> accountProvisioner.grantRealmRoles(a.id(), application.getGrantedRoles()));
        return account.isPresent();
    }
}
