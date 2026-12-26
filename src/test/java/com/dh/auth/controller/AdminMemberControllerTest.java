package com.dh.auth.controller;

import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.dh.auth.audit.AdminAuditLogger;
import com.dh.auth.entity.Member;
import com.dh.auth.repository.MemberRepository;
import com.dh.auth.security.KeycloakClient;
import com.dh.auth.service.MemberWithdrawalService;

/**
 * {@link AdminMemberController#list} 배치 조회·null 안전 계약 단위 검증.
 */
class AdminMemberControllerTest {

    private final KeycloakClient keycloakClient = mock(KeycloakClient.class);
    private final MemberRepository memberRepository = mock(MemberRepository.class);
    private final MemberWithdrawalService memberWithdrawalService = mock(MemberWithdrawalService.class);
    private final AdminAuditLogger auditLogger = mock(AdminAuditLogger.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new AdminMemberController(keycloakClient, memberRepository, memberWithdrawalService, auditLogger)).build();

    @Test
    @DisplayName("currentGrade 가 null 인 회원이어도 NPE 없이 gradeName=null 로 반환하고 배치 조회는 1회만 호출한다")
    void null_grade_안전_및_배치_조회_1회() throws Exception {
        Member memberWithNullGrade = new Member("sub-1", null);
        when(keycloakClient.listUsers(0, 20, null)).thenReturn(List.of(
                new KeycloakClient.AdminUserSummary("sub-1", "a@posselect.com", "김하나", true, true, 1700000000000L),
                new KeycloakClient.AdminUserSummary("sub-2", "b@posselect.com", "이둘", false, true, 1700000100000L)));
        when(keycloakClient.countUsers(null)).thenReturn(2);
        when(memberRepository.findAllByKeycloakUserIdInWithGrade(List.of("sub-1", "sub-2")))
                .thenReturn(List.of(memberWithNullGrade));

        mvc.perform(get("/api/admin/members"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].keycloakUserId").value("sub-1"))
                .andExpect(jsonPath("$.items[0].linkedToLocal").value(true))
                .andExpect(jsonPath("$.items[0].gradeName").doesNotExist())
                .andExpect(jsonPath("$.items[1].keycloakUserId").value("sub-2"))
                .andExpect(jsonPath("$.items[1].linkedToLocal").value(false))
                .andExpect(jsonPath("$.items[1].gradeName").doesNotExist());

        verify(memberRepository, times(1)).findAllByKeycloakUserIdInWithGrade(List.of("sub-1", "sub-2"));
        verify(memberRepository, never()).findByKeycloakUserId(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Keycloak 목록이 비어 있으면 DB 배치 조회를 호출하지 않는다")
    void 빈_목록이면_DB_조회_생략() throws Exception {
        when(keycloakClient.listUsers(0, 20, null)).thenReturn(List.of());
        when(keycloakClient.countUsers(null)).thenReturn(0);

        mvc.perform(get("/api/admin/members"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.items").isEmpty());

        verify(memberRepository, never()).findAllByKeycloakUserIdInWithGrade(anyCollection());
    }
}
