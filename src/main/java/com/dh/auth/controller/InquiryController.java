package com.dh.auth.controller;

import java.util.List;
import java.util.NoSuchElementException;

import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.config.CustomerJwtVerifier;
import com.dh.auth.config.CustomerPrincipal;
import com.dh.auth.dto.AuthDtos.ErrorResponse;
import com.dh.auth.dto.InquiryDtos.CreateInquiryRequest;
import com.dh.auth.dto.InquiryDtos.InquiryResponse;
import com.dh.auth.dto.InquiryDtos.UpdateInquiryRequest;
import com.dh.auth.entity.CustomerInquiry;
import com.dh.auth.service.InquiryService;

import jakarta.validation.Valid;

/**
 * 고객 1:1 문의 API (gateway#335).
 *
 * <p>회원은 JWT 서명 재검증으로 확보한 Keycloak {@code sub} 로만 식별한다(auth.api#82).
 * 위조 {@code X-User-Id} 헤더 단독 호출은 401. 타인 문의 상세 조회는 존재 여부를 노출하지 않기 위해
 * 403 이 아니라 404 를 반환한다.
 */
@Validated
@RestController
@RequestMapping("/api/inquiries")
public class InquiryController {

    private static final String ACCESS_TOKEN_COOKIE = "ACCESS_TOKEN";

    private final InquiryService inquiryService;
    private final CustomerJwtVerifier customerJwtVerifier;

    public InquiryController(
            InquiryService inquiryService,
            CustomerJwtVerifier customerJwtVerifier) {
        this.inquiryService = inquiryService;
        this.customerJwtVerifier = customerJwtVerifier;
    }

    @PostMapping
    public ResponseEntity<InquiryResponse> create(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @Valid @RequestBody CreateInquiryRequest request) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        CustomerInquiry created = inquiryService.create(principal.userId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(InquiryResponse.from(created));
    }

    @GetMapping("/me")
    public ResponseEntity<List<InquiryResponse>> listMine(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Page<CustomerInquiry> result = inquiryService.listMine(principal.userId(), page, size);
        List<InquiryResponse> body = result.getContent().stream().map(InquiryResponse::from).toList();
        return ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(result.getTotalElements()))
                .body(body);
    }

    @GetMapping("/{id}")
    public ResponseEntity<InquiryResponse> getMine(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @PathVariable Long id) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return inquiryService.getMine(principal.userId(), id)
                .map(inquiry -> ResponseEntity.ok(InquiryResponse.from(inquiry)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** 본인 문의 수정(OPEN 상태만 허용, gateway#463). 타인·미존재 404, 답변 완료 409. */
    @PutMapping("/{id}")
    public ResponseEntity<?> updateMine(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @PathVariable Long id,
            @Valid @RequestBody UpdateInquiryRequest request) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        try {
            return ResponseEntity.ok(inquiryService.updateMine(principal.userId(), id, request));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ErrorResponse(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse(e.getMessage()));
        }
    }

    /** 본인 문의 삭제(OPEN 상태만 허용, gateway#463). 타인·미존재 404, 답변 완료 409. */
    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteMine(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @PathVariable Long id) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        try {
            inquiryService.deleteMine(principal.userId(), id);
            return ResponseEntity.noContent().build();
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ErrorResponse(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse(e.getMessage()));
        }
    }
}
