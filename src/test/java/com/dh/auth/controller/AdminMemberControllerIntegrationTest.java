package com.dh.auth.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.dh.auth.config.AdminJwtVerifier;
import com.dh.auth.config.AdminPrincipal;
import com.dh.auth.entity.Member;
import com.dh.auth.entity.MemberGrade;
import com.dh.auth.repository.MemberGradeRepository;
import com.dh.auth.repository.MemberRepository;
import com.dh.auth.security.KeycloakClient;

/**
 * {@code GET /api/admin/members} 실제 Postgres + {@code open-in-view: false} 통합 검증.
 *
 * <p>클래스 레벨 {@code @Transactional} 을 두지 않는다 — 트랜잭션을 열면
 * {@code Member.currentGrade} (LAZY) 의 {@code LazyInitializationException} 을 가린다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@Testcontainers
class AdminMemberControllerIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withStartupTimeout(Duration.ofMinutes(3));

    @MockitoBean
    private KeycloakClient keycloakClient;

    @MockitoBean
    private AdminJwtVerifier adminJwtVerifier;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private MemberGradeRepository memberGradeRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        jdbc.update("DELETE FROM admin_audit_logs");
        jdbc.update("DELETE FROM member_grade_history");
        jdbc.update("DELETE FROM member_addresses");
        jdbc.update("DELETE FROM phone_verifications");
        jdbc.update("DELETE FROM members");
        given(adminJwtVerifier.verify("valid-member-manager-token"))
                .willReturn(new AdminPrincipal("staff-sub-1", "member-admin@posselect.com", Set.of("MEMBER_MANAGER")));
    }

    @Test
    @DisplayName("로컬 Member + MemberGrade 가 있는 회원 목록 조회 시 LazyInitializationException 없이 200 과 gradeName 을 반환한다")
    void 회원_목록_조회_등급_정상_반환_및_좀비_혼합() throws Exception {
        MemberGrade goldGrade = memberGradeRepository.findByCode("GOLD").orElseThrow();
        String linkedSub = UUID.randomUUID().toString();
        String zombieSub = UUID.randomUUID().toString();
        memberRepository.save(new Member(linkedSub, goldGrade));

        given(keycloakClient.listUsers(0, 20, null)).willReturn(List.of(
                new KeycloakClient.AdminUserSummary(
                        linkedSub, "linked@posselect.com", "김연동", true, true, 1700000000000L),
                new KeycloakClient.AdminUserSummary(
                        zombieSub, "zombie@posselect.com", "박좀비", false, true, 1700000100000L)));
        given(keycloakClient.countUsers(null)).willReturn(2);

        mvc.perform(get("/api/admin/members")
                        .header("Authorization", "Bearer valid-member-manager-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].keycloakUserId").value(linkedSub))
                .andExpect(jsonPath("$.items[0].linkedToLocal").value(true))
                .andExpect(jsonPath("$.items[0].gradeName").value("골드"))
                .andExpect(jsonPath("$.items[0].joinedAt").isNotEmpty())
                .andExpect(jsonPath("$.items[1].keycloakUserId").value(zombieSub))
                .andExpect(jsonPath("$.items[1].linkedToLocal").value(false))
                .andExpect(jsonPath("$.items[1].gradeName").doesNotExist())
                .andExpect(jsonPath("$.items[1].joinedAt").doesNotExist());
    }

    @Test
    @DisplayName("Keycloak 목록이 비어 있으면 빈 items 와 total=0 을 반환한다")
    void 빈_목록_조회() throws Exception {
        given(keycloakClient.listUsers(anyInt(), anyInt(), any())).willReturn(List.of());
        given(keycloakClient.countUsers(any())).willReturn(0);

        mvc.perform(get("/api/admin/members")
                        .header("Authorization", "Bearer valid-member-manager-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.items").isEmpty());
    }
}
