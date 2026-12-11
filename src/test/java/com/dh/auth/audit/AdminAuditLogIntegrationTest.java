package com.dh.auth.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.dh.auth.config.AdminPrincipal;
import com.dh.auth.config.OrderApiClient;
import com.dh.auth.controller.AdminMemberController;
import com.dh.auth.controller.AdminMemberGradeController;
import com.dh.auth.dto.AdminMemberGradeDtos.GradeAdjustRequest;
import com.dh.auth.entity.Member;
import com.dh.auth.entity.MemberGrade;
import com.dh.auth.repository.MemberGradeRepository;
import com.dh.auth.repository.MemberRepository;
import com.dh.auth.security.KeycloakClient;

/**
 * 관리자 행위 감사 기록(gateway#330) auth.api 실 DB 통합 검증.
 *
 * <p>회원 목록 개인정보 조회·회원 파기·회원 등급 수동 변경이 {@code admin_audit_logs} 에
 * 행위자 sub·역할·행위·대상·요약으로 저장되고, 검색어 등 개인정보 원문이 summary 에
 * 들어가지 않는지 실제 Postgres 로 검증한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers
class AdminAuditLogIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withStartupTimeout(Duration.ofMinutes(3));

    @MockitoBean
    private KeycloakClient keycloakClient;
    @MockitoBean
    private OrderApiClient orderApiClient;

    @Autowired
    private AdminMemberController adminMemberController;
    @Autowired
    private AdminMemberGradeController adminMemberGradeController;
    @Autowired
    private MemberRepository memberRepository;
    @Autowired
    private MemberGradeRepository gradeRepository;
    @Autowired
    private AdminAuditLogRepository auditRepository;
    @Autowired
    private JdbcTemplate jdbc;

    private static final AdminPrincipal ADMIN =
            new AdminPrincipal("staff-sub-auth-1", "member-admin@posselect.com", Set.of("MEMBER_MANAGER"));

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM admin_audit_logs");
    }

    @Test
    @DisplayName("관리자 회원 목록 조회 시 admin_audit_logs 에 남고 검색어 PII 원문은 저장되지 않는다")
    void memberListViewWritesPiiFreeAuditRow() {
        given(keycloakClient.listUsers(anyInt(), anyInt(), any()))
                .willReturn(List.of(new KeycloakClient.AdminUserSummary(
                        "user-sub-1", "hong@example.com", "홍길동", true, true, 1700000000000L)));
        given(keycloakClient.countUsers(any())).willReturn(1);

        adminMemberController.list(0, 20, "홍길동", ADMIN);

        List<AdminAuditLog> rows = auditRepository.findAll();
        assertThat(rows).hasSize(1);
        AdminAuditLog row = rows.get(0);
        assertThat(row.getActorSub()).isEqualTo("staff-sub-auth-1");
        assertThat(row.getActorRoles()).isEqualTo("MEMBER_MANAGER");
        assertThat(row.getAction()).isEqualTo("MEMBER_LIST_VIEW");
        assertThat(row.getTargetType()).isEqualTo("MEMBER");
        assertThat(row.getSummary()).contains("hasSearch=true").contains("resultCount=1")
                .doesNotContain("홍길동", "hong@example.com");
    }

    @Test
    @DisplayName("관리자 회원 등급 수동 변경 및 회원 파기 시 admin_audit_logs 에 기록된다")
    void gradeAdjustAndMemberDeleteWriteAuditRows() {
        String memberSub = UUID.randomUUID().toString();
        MemberGrade defaultGrade = gradeRepository.findByIsDefaultTrue().orElseThrow();
        MemberGrade otherGrade = gradeRepository.findAll().stream()
                .filter(g -> !g.getCode().equals(defaultGrade.getCode()))
                .findFirst()
                .orElseThrow();
        memberRepository.save(new Member(memberSub, defaultGrade));

        adminMemberGradeController.adjustMemberGrade(
                memberSub, new GradeAdjustRequest(otherGrade.getCode(), "VIP 테스트 승급"), ADMIN);

        given(keycloakClient.findUserById(memberSub))
                .willReturn(Optional.of(new KeycloakClient.AdminUserSummary(
                        memberSub, "target@example.com", "김철수", true, true, 1700000000000L)));
        given(keycloakClient.deleteUserById(memberSub)).willReturn(true);

        adminMemberController.delete(memberSub, ADMIN);

        List<AdminAuditLog> rows = auditRepository.findByTargetTypeAndTargetIdOrderByCreatedAtDesc("MEMBER", memberSub);
        assertThat(rows).extracting(AdminAuditLog::getAction)
                .containsExactlyInAnyOrder("MEMBER_GRADE_ADJUST", "MEMBER_DELETE");
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.getActorSub()).isEqualTo("staff-sub-auth-1");
            assertThat(row.getSummary()).doesNotContain("김철수", "target@example.com");
        });
    }
}
