package com.dh.auth.entity;

/** 이메일 인증번호의 용도 (gateway#433). 한 용도로 받은 번호와 토큰은 다른 가입에 쓸 수 없다. */
public enum SignupPurpose {
    /** 고객 회원가입 */
    CUSTOMER_SIGNUP,
    /** 협력사(판매자) 입점 신청 */
    PARTNER_SIGNUP,
    /** 관리자 화면 직원 가입 신청 (gateway#434) */
    STAFF_SIGNUP
}
