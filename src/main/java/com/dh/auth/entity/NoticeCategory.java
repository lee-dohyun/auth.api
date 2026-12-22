package com.dh.auth.entity;

/** 공지사항 분류 (gateway Wiki Glossary §6-5). 값을 더하면 {@code notices.category} CHECK 도 넓혀야 한다. */
public enum NoticeCategory {
    /** 공지 */
    NOTICE,
    /** 이벤트 */
    EVENT,
    /** 점검 */
    MAINTENANCE
}
