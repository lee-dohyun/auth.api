package com.dh.auth.service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.dh.auth.config.ProductApiClient;
import com.dh.auth.config.ProductApiClient.SellerApplication;
import com.dh.auth.config.ProductApiClient.SignupSeller;
import com.dh.auth.dto.PartnerSignupDtos.PartnerSignupRequest;
import com.dh.auth.entity.PartnerSignupApplication;
import com.dh.auth.entity.SignupPurpose;
import com.dh.auth.security.PasswordHash;
import com.dh.auth.security.RealmAccountProvisioner;

/**
 * 협력사 화면 가입 (gateway#433).
 *
 * <p>신청 때는 Keycloak 을 보지 않는다. 이미 가입된 주소라도 처리 과정과 응답이 같아 가입 여부가 새지 않고,
 * 승인 전에는 로그인할 계정 자체가 없다. 계정은 판매자가 {@code ACTIVE} 가 된 뒤에 만든다.
 */
@Service
public class PartnerSignupService {

    public enum ActivationStatus {
        CREATED,
        /** 이 판매자의 계정이 이미 있다. */
        ALREADY_ACTIVE,
        /** 화면 가입으로 들어온 판매자가 아니거나 보관 기간이 지나 신청이 지워졌다. */
        NO_APPLICATION,
        SELLER_NOT_ACTIVE,
        /** 같은 이메일의 다른 계정이 이미 있다. */
        EMAIL_IN_USE
    }

    public record Activation(ActivationStatus status, String username) {
    }

    private final PartnerSignupStore store;
    private final EmailOtpService emailOtpService;
    private final ProductApiClient productApiClient;
    private final RealmAccountProvisioner accountProvisioner;

    public PartnerSignupService(PartnerSignupStore store, EmailOtpService emailOtpService,
            ProductApiClient productApiClient, RealmAccountProvisioner partnerAccountProvisioner) {
        this.store = store;
        this.emailOtpService = emailOtpService;
        this.productApiClient = productApiClient;
        this.accountProvisioner = partnerAccountProvisioner;
    }

    /**
     * 신청을 접수한다. product.api 호출이 실패하면 예외가 그대로 나가고, 토큰을 아직 소진하지 않았으므로 같은 내용으로
     * 다시 낼 수 있다(신청 번호가 같아 판매자가 두 번 생기지 않는다).
     *
     * @return 이메일 확인이 없거나 만료됐으면 false
     */
    public boolean apply(PartnerSignupRequest request) {
        String email = EmailOtpStore.normalize(request.email());
        // 비밀번호 해시는 일부러 무겁다. 인증 없이 불러 CPU 를 태우지 못하게 먼저 거른다.
        if (!emailOtpService.isVerified(email, SignupPurpose.PARTNER_SIGNUP, request.emailVerificationToken())) {
            return false;
        }
        PasswordHash hash = PasswordHash.create(email, request.password());
        Optional<UUID> applicationId = store.submit(email, request.emailVerificationToken(), hash.serialize());
        if (applicationId.isEmpty()) {
            return false;
        }
        productApiClient.submitSellerApplication(applicationId.get(), new SellerApplication(
                request.name().trim(),
                formatBusinessNo(request.businessRegistrationNo()),
                blankToNull(request.mailOrderSalesNo()),
                request.representativeName().trim(),
                request.address().trim(),
                request.phone().trim(),
                email));
        emailOtpService.consume(email, SignupPurpose.PARTNER_SIGNUP, request.emailVerificationToken());
        return true;
    }

    /** 승인된 판매자의 로그인 계정을 만든다. 여러 번 불러도 계정은 하나다. */
    public Activation activate(long sellerId) {
        SignupSeller seller = productApiClient.findSignupSeller(sellerId).orElse(null);
        PartnerSignupApplication application =
                seller == null ? null : store.find(seller.signupApplicationId()).orElse(null);
        if (application == null) {
            return new Activation(ActivationStatus.NO_APPLICATION, null);
        }
        String email = application.getEmail();
        if (application.getActivatedAt() != null) {
            return new Activation(ActivationStatus.ALREADY_ACTIVE, email);
        }
        if (!"ACTIVE".equals(seller.status())) {
            return new Activation(ActivationStatus.SELLER_NOT_ACTIVE, email);
        }
        Map<String, List<String>> attributes = Map.of("seller_id", List.of(String.valueOf(sellerId)));
        boolean created = accountProvisioner.createAccount(
                email, seller.name(), attributes, PasswordHash.parse(application.getPasswordHash()));
        if (!created && !belongsTo(email, sellerId)) {
            return new Activation(ActivationStatus.EMAIL_IN_USE, email);
        }
        store.markActivated(application.getPublicId());
        return new Activation(created ? ActivationStatus.CREATED : ActivationStatus.ALREADY_ACTIVE, email);
    }

    public int purgeExpired() {
        return store.purgeExpired();
    }

    private boolean belongsTo(String email, long sellerId) {
        return accountProvisioner.findByUsername(email)
                .map(account -> account.attributes().getOrDefault("seller_id", List.of()))
                .filter(values -> values.contains(String.valueOf(sellerId)))
                .isPresent();
    }

    private static String formatBusinessNo(String raw) {
        String digits = raw.replace("-", "");
        return digits.substring(0, 3) + "-" + digits.substring(3, 5) + "-" + digits.substring(5);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
