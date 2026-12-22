package com.dh.auth.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.dto.FaqDtos.PublicFaq;
import com.dh.auth.service.FaqService;

/** FAQ 공개 조회 — 로그인 없이 누구나 호출한다. 게시된 글만 나간다 (gateway#417). */
@RestController
@RequestMapping("/api/faqs")
public class FaqController {

    private final FaqService service;

    public FaqController(FaqService service) {
        this.service = service;
    }

    @GetMapping
    public List<PublicFaq> list() {
        return service.listPublished().stream().map(PublicFaq::from).toList();
    }
}
