package com.dh.auth.service;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.dh.auth.config.ProductApiClient;
import com.dh.auth.security.KeycloakClient;

/**
 * 회원 탈퇴의 전체 순서 (gateway#446). 고객 탈퇴와 관리자 삭제가 같이 쓴다.
 *
 * <ol>
 *   <li>회원 정보를 지우고, 상품 쪽 파기 요청을 같은 트랜잭션에 남긴다</li>
 *   <li>product.api 에 파기를 요청한다. 실패해도 탈퇴는 계속하고 {@link #retryPending} 이 성공할 때까지 다시 한다</li>
 *   <li>Keycloak 계정을 지운다</li>
 * </ol>
 *
 * <p>1·3 이 실패하면 예외를 올린다. 그때 Keycloak 계정은 남아 있으므로 고객이 다시 탈퇴할 수 있다.
 * 원격 호출이 있으므로 이 클래스에 {@code @Transactional} 을 붙이지 말 것.
 */
@Service
public class MemberWithdrawalService {

    private static final Logger log = LoggerFactory.getLogger(MemberWithdrawalService.class);
    private static final int BATCH_SIZE = 50;
    /** 이만큼 실패하면(약 30분) 운영자가 봐야 할 일로 보고 ERROR 로 남긴다. */
    private static final int ALERT_ATTEMPTS = 5;

    private final MemberPurgeService memberPurgeService;
    private final MemberPurgeTaskStore taskStore;
    private final ProductApiClient productApiClient;
    private final KeycloakClient keycloakClient;

    public MemberWithdrawalService(
            MemberPurgeService memberPurgeService,
            MemberPurgeTaskStore taskStore,
            ProductApiClient productApiClient,
            KeycloakClient keycloakClient) {
        this.memberPurgeService = memberPurgeService;
        this.taskStore = taskStore;
        this.productApiClient = productApiClient;
        this.keycloakClient = keycloakClient;
    }

    /** @param productDataPurged false 면 상품 쪽 파기가 아직 남아 재시도를 기다린다 */
    public record WithdrawalResult(
            MemberPurgeService.PurgeResult local, boolean productDataPurged, boolean keycloakDeleted) {
    }

    public WithdrawalResult withdraw(String keycloakUserId) {
        MemberPurgeService.PurgeResult local = memberPurgeService.purgeLocalData(keycloakUserId);
        boolean productDataPurged = purgeProductDataNow(keycloakUserId);
        boolean keycloakDeleted = keycloakClient.deleteUserById(keycloakUserId);
        return new WithdrawalResult(local, productDataPurged, keycloakDeleted);
    }

    /** 남은 상품 쪽 파기를 다시 시도한다. */
    public void retryPending() {
        taskStore.claimDue(BATCH_SIZE).forEach(this::attempt);
    }

    private boolean purgeProductDataNow(String keycloakUserId) {
        try {
            List<MemberPurgeTaskStore.Task> tasks = taskStore.claim(keycloakUserId);
            return tasks.stream().allMatch(this::attempt);
        } catch (RuntimeException e) {
            // 요청 행은 이미 커밋돼 있으므로 스케줄러가 이어받는다. 여기서 멈추면 계정만 남는다.
            log.warn("[탈퇴파기] 상품 쪽 파기를 바로 처리하지 못했다. 재시도한다.", e);
            return false;
        }
    }

    private boolean attempt(MemberPurgeTaskStore.Task task) {
        try {
            productApiClient.purgeMemberData(task.keycloakUserId());
            taskStore.complete(task.id());
            return true;
        } catch (RuntimeException e) {
            taskStore.recordFailure(task.id(), e.toString());
            if (task.attempts() >= ALERT_ATTEMPTS) {
                log.error("[탈퇴파기] 상품 쪽 개인정보 파기가 {}번 실패했다. taskId={}", task.attempts(), task.id(), e);
            } else {
                log.warn("[탈퇴파기] 상품 쪽 개인정보 파기 실패({}번째). 재시도한다. taskId={}",
                        task.attempts(), task.id(), e);
            }
            return false;
        }
    }
}
