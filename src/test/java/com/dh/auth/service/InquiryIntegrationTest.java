package com.dh.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.dh.auth.audit.AdminAuditLog;
import com.dh.auth.audit.AdminAuditLogRepository;
import com.dh.auth.config.AdminPrincipal;
import com.dh.auth.config.OrderApiClient;
import com.dh.auth.controller.AdminInquiryController;
import com.dh.auth.dto.InquiryDtos.AdminInquiryResponse;
import com.dh.auth.dto.InquiryDtos.AnswerInquiryRequest;
import com.dh.auth.dto.InquiryDtos.CreateInquiryRequest;
import com.dh.auth.entity.CustomerInquiry;
import com.dh.auth.entity.InquiryCategory;
import com.dh.auth.entity.InquiryStatus;
import com.dh.auth.entity.Notification;
import com.dh.auth.repository.CustomerInquiryRepository;
import com.dh.auth.repository.NotificationRepository;
import com.dh.auth.security.KeycloakClient;

/**
 * 1:1 고객 문의 실 DB 통합 검증 (gateway#335).
 *
 * <p>Flyway V14 스키마, 고객 생성/목록/소유자 404 격리, 트랜잭션 외부 운영자 알림 메일 발송 및
 * SMTP 장애 내성, 관리자 필터 조회·답변·감사 로그(PII 배제)를 실제 Postgres 로 검증한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers
class InquiryIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withStartupTimeout(Duration.ofMinutes(3));

    @MockitoBean
    private KeycloakClient keycloakClient;
    @MockitoBean
    private OrderApiClient orderApiClient;
    @MockitoBean
    private JavaMailSenderImpl mailSender;

    @Autowired
    private InquiryService inquiryService;
    @Autowired
    private AdminInquiryController adminInquiryController;
    @Autowired
    private CustomerInquiryRepository inquiryRepository;
    @Autowired
    private AdminAuditLogRepository auditLogRepository;
    @Autowired
    private MemberService memberService;
    @Autowired
    private NotificationService notificationService;
    @Autowired
    private NotificationRepository notificationRepository;
    @Autowired
    private JdbcTemplate jdbc;

    private static final AdminPrincipal ADMIN =
            new AdminPrincipal("staff-sub-cs-1", "cs-admin@posselect.com", Set.of("MEMBER_MANAGER"));

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM notifications");
        jdbc.update("DELETE FROM customer_inquiries");
        jdbc.update("DELETE FROM admin_audit_logs");
        reset(mailSender);
    }

    @Test
    @DisplayName("문의 생성 시 커밋 후 트랜잭션 바깥에서 운영자 알림 메일을 발송한다")
    void createCommitsThenNotifiesOutsideTransaction() {
        AtomicBoolean txActiveDuringMail = new AtomicBoolean(true);
        AtomicBoolean rowVisibleInDbDuringMail = new AtomicBoolean(false);
        doAnswer(invocation -> {
            txActiveDuringMail.set(TransactionSynchronizationManager.isActualTransactionActive());
            Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM customer_inquiries", Integer.class);
            rowVisibleInDbDuringMail.set(count != null && count == 1);
            return null;
        }).when(mailSender).send(any(SimpleMailMessage.class));

        CustomerInquiry created = inquiryService.create(
                "user-sub-1",
                new CreateInquiryRequest(InquiryCategory.ORDER, 1001L, "주문 취소 문의", "취소 처리 부탁드립니다."));

        assertThat(created.getId()).isNotNull();
        assertThat(created.getStatus()).isEqualTo(InquiryStatus.OPEN);
        assertThat(created.getOrderId()).isEqualTo(1001L);
        assertThat(txActiveDuringMail.get()).isFalse();
        assertThat(rowVisibleInDbDuringMail.get()).isTrue();
        verify(mailSender, times(1)).send(any(SimpleMailMessage.class));
    }

    @Test
    @DisplayName("SMTP 장애가 나도 문의 접수는 정상 저장된다")
    void createSucceedsWhenMailFails() {
        doThrow(new MailSendException("SMTP down"))
                .when(mailSender).send(any(SimpleMailMessage.class));

        CustomerInquiry created = inquiryService.create(
                "user-sub-1",
                new CreateInquiryRequest(InquiryCategory.PAYMENT, null, "결제 오류", "결제가 두 번 되었어요."));

        assertThat(created.getId()).isNotNull();
        assertThat(inquiryRepository.findById(created.getId())).isPresent();
    }

    @Test
    @DisplayName("내 문의 목록은 본인 것만 최신순으로 보이고 타인 문의 상세는 조회되지 않는다")
    void listMineAndOwnerIsolation() {
        CustomerInquiry first = inquiryService.create(
                "user-sub-1",
                new CreateInquiryRequest(InquiryCategory.PRODUCT, null, "첫 문의", "내용 1"));
        CustomerInquiry second = inquiryService.create(
                "user-sub-1",
                new CreateInquiryRequest(InquiryCategory.DELIVERY, 55L, "둘째 문의", "내용 2"));
        CustomerInquiry other = inquiryService.create(
                "user-sub-2",
                new CreateInquiryRequest(InquiryCategory.ACCOUNT, null, "타인 문의", "타인 내용"));

        var page = inquiryService.listMine("user-sub-1", 0, 20);
        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent()).extracting(CustomerInquiry::getId)
                .containsExactly(second.getId(), first.getId());

        assertThat(inquiryService.getMine("user-sub-1", first.getId())).isPresent();
        assertThat(inquiryService.getMine("user-sub-1", other.getId())).isEmpty();
    }

    @Test
    @DisplayName("관리자 목록 필터·상세·답변 등록 및 PII 없는 감사 로그 기록")
    void adminListFilterAnswerAndAuditLog() {
        CustomerInquiry openOne = inquiryService.create(
                "user-sub-1",
                new CreateInquiryRequest(InquiryCategory.DELIVERY, 777L, "홍길동 배송 문의", "010-1234-5678 연락주세요"));
        CustomerInquiry toAnswer = inquiryService.create(
                "user-sub-2",
                new CreateInquiryRequest(InquiryCategory.OTHER, null, "기타 문의", "문의 본문입니다."));

        ResponseEntity<AdminInquiryResponse> answeredRes = adminInquiryController.answer(
                toAnswer.getId(),
                new AnswerInquiryRequest("김철수님 확인 후 처리 완료했습니다."),
                ADMIN);

        assertThat(answeredRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(answeredRes.getBody()).isNotNull();
        assertThat(answeredRes.getBody().status()).isEqualTo(InquiryStatus.ANSWERED);
        assertThat(answeredRes.getBody().answeredBySub()).isEqualTo("staff-sub-cs-1");
        assertThat(answeredRes.getBody().answeredAt()).isNotNull();

        ResponseEntity<List<AdminInquiryResponse>> openList = adminInquiryController.list(InquiryStatus.OPEN, 0, 20);
        assertThat(openList.getHeaders().getFirst("X-Total-Count")).isEqualTo("1");
        assertThat(openList.getBody()).extracting(AdminInquiryResponse::id).containsExactly(openOne.getId());

        ResponseEntity<List<AdminInquiryResponse>> answeredList =
                adminInquiryController.list(InquiryStatus.ANSWERED, 0, 20);
        assertThat(answeredList.getHeaders().getFirst("X-Total-Count")).isEqualTo("1");
        assertThat(answeredList.getBody()).extracting(AdminInquiryResponse::id).containsExactly(toAnswer.getId());

        ResponseEntity<AdminInquiryResponse> detail = adminInquiryController.detail(toAnswer.getId());
        assertThat(detail.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(detail.getBody().answerContent()).isEqualTo("김철수님 확인 후 처리 완료했습니다.");

        List<AdminAuditLog> audits = auditLogRepository.findByTargetTypeAndTargetIdOrderByCreatedAtDesc(
                "INQUIRY", String.valueOf(toAnswer.getId()));
        assertThat(audits).hasSize(1);
        AdminAuditLog audit = audits.get(0);
        assertThat(audit.getActorSub()).isEqualTo("staff-sub-cs-1");
        assertThat(audit.getActorRoles()).isEqualTo("MEMBER_MANAGER");
        assertThat(audit.getAction()).isEqualTo("INQUIRY_ANSWER");
        assertThat(audit.getSummary())
                .contains("category=OTHER")
                .contains("answerLength=")
                .doesNotContain("김철수", "홍길동", "010-1234-5678", "문의 본문");
    }

    @Test
    @DisplayName("문의 답변 등록 시 INQUIRY_ANSWERED 인앱 알림이 멱등 생성되며 재답변해도 중복되지 않는다")
    void answerCreatesIdempotentInAppNotification() {
        String memberSub = java.util.UUID.randomUUID().toString();
        memberService.createMemberForSocialLogin(memberSub);
        CustomerInquiry inquiry = inquiryService.create(
                memberSub,
                new CreateInquiryRequest(InquiryCategory.ORDER, 2002L, "배송지 변경 요청", "주소를 바꾸고 싶습니다."));

        inquiryService.answer(inquiry.getId(), "변경 완료했습니다.", "staff-sub-cs-1");
        inquiryService.answer(inquiry.getId(), "추가 안내: 내일 출고됩니다.", "staff-sub-cs-1");

        NotificationService.Inbox inbox = notificationService.inbox(memberSub, 10).orElseThrow();
        assertThat(inbox.items()).hasSize(1);
        Notification n = inbox.items().get(0);
        assertThat(n.getType()).isEqualTo("INQUIRY_ANSWERED");
        assertThat(n.getDedupKey()).isEqualTo("inquiry-answered:" + inquiry.getId());
        assertThat(n.getLinkUrl()).isEqualTo("https://customer.posselect.com/inquiries");
        assertThat(n.getTitle()).isNotBlank();
        assertThat(n.getBody()).contains("배송지 변경 요청");
    }

    @Test
    @DisplayName("로컬 회원 행이 없는 사용자의 문의에 답변해도 예외 없이 완료되고 알림은 생성되지 않는다")
    void answerSucceedsWhenLocalMemberMissing() {
        CustomerInquiry inquiry = inquiryService.create(
                "missing-member-sub",
                new CreateInquiryRequest(InquiryCategory.OTHER, null, "비연동 문의", "본문"));

        var answered = inquiryService.answer(inquiry.getId(), "답변 내용", "staff-sub-cs-1");

        assertThat(answered).isPresent();
        assertThat(answered.get().getStatus()).isEqualTo(InquiryStatus.ANSWERED);
        assertThat(notificationRepository.count()).isZero();
    }

    @Test
    @DisplayName("OPEN 문의는 본인이 수정·삭제할 수 있고, 타인은 404, ANSWERED 는 409 예외가 발생한다")
    void updateAndDeleteMineLifecycle() {
        CustomerInquiry open = inquiryService.create(
                "user-sub-1",
                new CreateInquiryRequest(InquiryCategory.ORDER, 100L, "원본 제목", "원본 내용"));

        var updated = inquiryService.updateMine(
                "user-sub-1",
                open.getId(),
                new com.dh.auth.dto.InquiryDtos.UpdateInquiryRequest(
                        InquiryCategory.DELIVERY, 200L, "수정 제목", "수정 내용"));
        assertThat(updated.category()).isEqualTo(InquiryCategory.DELIVERY);
        assertThat(updated.orderId()).isEqualTo(200L);
        assertThat(updated.title()).isEqualTo("수정 제목");
        assertThat(updated.content()).isEqualTo("수정 내용");

        assertThatThrownBy(() -> inquiryService.updateMine(
                "user-sub-2",
                open.getId(),
                new com.dh.auth.dto.InquiryDtos.UpdateInquiryRequest(
                        InquiryCategory.OTHER, null, "해킹 시도", "내용")))
                .isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> inquiryService.deleteMine("user-sub-2", open.getId()))
                .isInstanceOf(NoSuchElementException.class);

        inquiryService.deleteMine("user-sub-1", open.getId());
        assertThat(inquiryRepository.findById(open.getId())).isEmpty();

        CustomerInquiry answered = inquiryService.create(
                "user-sub-1",
                new CreateInquiryRequest(InquiryCategory.PRODUCT, null, "답변될 문의", "본문"));
        inquiryService.answer(answered.getId(), "답변 완료", "staff-sub-cs-1");

        assertThatThrownBy(() -> inquiryService.updateMine(
                "user-sub-1",
                answered.getId(),
                new com.dh.auth.dto.InquiryDtos.UpdateInquiryRequest(
                        InquiryCategory.OTHER, null, "수정 불가", "내용")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> inquiryService.deleteMine("user-sub-1", answered.getId()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(inquiryRepository.findById(answered.getId())).isPresent();
    }
}
