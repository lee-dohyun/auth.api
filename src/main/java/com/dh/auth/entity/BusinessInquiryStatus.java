package com.dh.auth.entity;

/** 사업 문의 처리 상태 (gateway#412). 접수 → 검토 중 → 완료. */
public enum BusinessInquiryStatus {
    RECEIVED,
    REVIEWING,
    COMPLETED
}
