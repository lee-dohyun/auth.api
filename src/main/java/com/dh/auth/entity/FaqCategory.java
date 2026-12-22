package com.dh.auth.entity;

/** 자주 묻는 질문 분류 (gateway Wiki Glossary §6-5). 값을 더하면 {@code faqs.category} CHECK 도 넓혀야 한다. */
public enum FaqCategory {
    /** 배송 */
    DELIVERY,
    /** 교환/반품 */
    RETURN_EXCHANGE,
    /** 회원 */
    MEMBER,
    /** 주문/결제 */
    ORDER_PAYMENT
}
