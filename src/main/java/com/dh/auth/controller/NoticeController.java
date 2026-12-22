package com.dh.auth.controller;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.dto.NoticeDtos.NoticeDetail;
import com.dh.auth.dto.NoticeDtos.NoticeSummary;
import com.dh.auth.service.NoticeService;

/** 공지 공개 조회 — 로그인 없이 누구나 호출한다. 게시된 글만 나간다 (gateway#417). */
@RestController
@RequestMapping("/api/notices")
public class NoticeController {

    private final NoticeService service;

    public NoticeController(NoticeService service) {
        this.service = service;
    }

    @GetMapping
    public List<NoticeSummary> list() {
        return service.listPublished().stream().map(NoticeSummary::from).toList();
    }

    /** 없는 글과 비공개 글은 똑같이 404 다 — 비공개 글이 있다는 사실을 알리지 않는다. */
    @GetMapping("/{publicId}")
    public ResponseEntity<NoticeDetail> get(@PathVariable String publicId) {
        return service.findPublished(publicId)
                .map(notice -> ResponseEntity.ok(NoticeDetail.from(notice)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
