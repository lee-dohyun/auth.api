package com.dh.auth.controller;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.dto.BusinessInquiryDtos.BusinessInquiryReceipt;
import com.dh.auth.dto.BusinessInquiryDtos.CreateBusinessInquiryRequest;
import com.dh.auth.service.BusinessInquiryService;

import jakarta.validation.Valid;

/**
 * 입점·광고 문의 접수 — 로그인 없이 누구나 호출한다 (gateway#412).
 *
 * <p>게이트웨이는 {@code www.posselect.com} 의 쓰기 요청을 전부 막고 이 경로의 POST 만
 * {@code auth-api-business-inquiries-home} 라우트(IP 레이트리밋)로 연다. 조회는 관리 API 에만 있다.
 */
@RestController
@RequestMapping("/api/business-inquiries")
public class BusinessInquiryController {

    private final BusinessInquiryService service;

    public BusinessInquiryController(BusinessInquiryService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BusinessInquiryReceipt create(@Valid @RequestBody CreateBusinessInquiryRequest request) {
        return BusinessInquiryReceipt.from(service.create(request));
    }
}
