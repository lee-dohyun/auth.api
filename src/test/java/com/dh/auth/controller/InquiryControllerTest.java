package com.dh.auth.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.dh.auth.config.CustomerJwtVerifier;
import com.dh.auth.config.CustomerPrincipal;
import com.dh.auth.config.ValidationExceptionHandler;
import com.dh.auth.dto.InquiryDtos.InquiryResponse;
import com.dh.auth.entity.CustomerInquiry;
import com.dh.auth.entity.InquiryCategory;
import com.dh.auth.service.InquiryService;

/** 고객 1:1 문의 HTTP 계약 및 인증/인가 검증 (gateway#335). */
class InquiryControllerTest {

    private static final String BEARER = "Bearer valid-jwt";
    private static final String VALID_BODY =
            "{\"category\":\"DELIVERY\",\"orderId\":42,\"title\":\"배송 지연 문의\",\"content\":\"언제 도착하나요?\"}";

    private InquiryService service;
    private CustomerJwtVerifier verifier;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(InquiryService.class);
        verifier = mock(CustomerJwtVerifier.class);
        when(verifier.verifyRequest(BEARER, null))
                .thenReturn(new CustomerPrincipal("sub-1", "u@example.com", "홍길동"));
        mvc = MockMvcBuilders.standaloneSetup(new InquiryController(service, verifier))
                .setControllerAdvice(new ValidationExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("유효한 JWT 가 없으면(위조 X-User-Id 포함) 생성·목록·상세·수정·삭제 전부 401")
    void 토큰이_없으면_401() throws Exception {
        mvc.perform(post("/api/inquiries")
                        .header("X-User-Id", "sub-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/inquiries/me").header("X-User-Id", "sub-1"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/inquiries/1").header("X-User-Id", "sub-1"))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/inquiries/1")
                        .header("X-User-Id", "sub-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/inquiries/1").header("X-User-Id", "sub-1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("문의 수정: OPEN 200, 미존재·타인 404, 답변 완료 409, 입력 오류 400")
    void 문의_수정() throws Exception {
        CustomerInquiry updated = sampleInquiry(10L, "sub-1");
        when(service.updateMine(eq("sub-1"), eq(10L), any())).thenReturn(InquiryResponse.from(updated));
        when(service.updateMine(eq("sub-1"), eq(99L), any())).thenThrow(new NoSuchElementException("문의를 찾을 수 없습니다."));
        when(service.updateMine(eq("sub-1"), eq(20L), any()))
                .thenThrow(new IllegalStateException("답변이 완료된 문의는 수정할 수 없습니다."));

        mvc.perform(put("/api/inquiries/10")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(10));

        mvc.perform(put("/api/inquiries/99")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("문의를 찾을 수 없습니다."));

        mvc.perform(put("/api/inquiries/20")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("답변이 완료된 문의는 수정할 수 없습니다."));

        mvc.perform(put("/api/inquiries/10")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"ORDER\",\"title\":\"\",\"content\":\"내용\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").exists());
    }

    @Test
    @DisplayName("문의 삭제: OPEN 204, 미존재·타인 404, 답변 완료 409")
    void 문의_삭제() throws Exception {
        doThrow(new NoSuchElementException("문의를 찾을 수 없습니다.")).when(service).deleteMine("sub-1", 99L);
        doThrow(new IllegalStateException("답변이 완료된 문의는 삭제할 수 없습니다.")).when(service).deleteMine("sub-1", 20L);

        mvc.perform(delete("/api/inquiries/10").header("Authorization", BEARER))
                .andExpect(status().isNoContent());

        mvc.perform(delete("/api/inquiries/99").header("Authorization", BEARER))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("문의를 찾을 수 없습니다."));

        mvc.perform(delete("/api/inquiries/20").header("Authorization", BEARER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("답변이 완료된 문의는 삭제할 수 없습니다."));
    }

    @Test
    @DisplayName("문의 생성 성공 시 201 Created 와 생성된 응답을 반환한다")
    void 문의_생성_201() throws Exception {
        CustomerInquiry inquiry = sampleInquiry(10L, "sub-1");
        when(service.create(eq("sub-1"), any())).thenReturn(inquiry);

        mvc.perform(post("/api/inquiries")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(10))
                .andExpect(jsonPath("$.category").value("DELIVERY"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.title").value("배송 지연 문의"))
                .andExpect(jsonPath("$.userId").doesNotExist());
    }

    @Test
    @DisplayName("제목이나 본문이 비어 있으면 400 Bad Request")
    void 입력값_검증_실패_400() throws Exception {
        String invalidBody = "{\"category\":\"ORDER\",\"title\":\"\",\"content\":\"내용\"}";

        mvc.perform(post("/api/inquiries")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").exists());
    }

    @Test
    @DisplayName("내 문의 목록은 X-Total-Count 헤더와 함께 200 OK 를 반환한다")
    void 내_문의_목록() throws Exception {
        CustomerInquiry inquiry = sampleInquiry(10L, "sub-1");
        when(service.listMine("sub-1", 0, 20))
                .thenReturn(new PageImpl<>(List.of(inquiry), PageRequest.of(0, 20), 1));

        mvc.perform(get("/api/inquiries/me").header("Authorization", BEARER))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "1"))
                .andExpect(jsonPath("$[0].id").value(10))
                .andExpect(jsonPath("$[0].status").value("OPEN"));
    }

    @Test
    @DisplayName("상세 조회: 본인 문의는 200, 타인 문의나 미존재 id 는 404")
    void 상세_조회_소유자_검증() throws Exception {
        CustomerInquiry inquiry = sampleInquiry(10L, "sub-1");
        when(service.getMine("sub-1", 10L)).thenReturn(Optional.of(inquiry));
        when(service.getMine("sub-1", 99L)).thenReturn(Optional.empty());

        mvc.perform(get("/api/inquiries/10").header("Authorization", BEARER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(10));

        mvc.perform(get("/api/inquiries/99").header("Authorization", BEARER))
                .andExpect(status().isNotFound());
    }

    private static CustomerInquiry sampleInquiry(Long id, String userId) {
        CustomerInquiry inquiry = new CustomerInquiry(userId, 42L, InquiryCategory.DELIVERY, "배송 지연 문의", "언제 도착하나요?");
        ReflectionTestUtils.setField(inquiry, "id", id);
        return inquiry;
    }
}
