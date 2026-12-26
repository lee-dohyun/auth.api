package com.dh.auth.entity;

/**
 * 직원 가입을 승인할 때 줄 수 있는 staff 렐름 역할 (gateway#434). {@code SYSTEM_ADMIN} 은 일부러 없다 —
 * 모든 권한을 여는 역할이라 가입 승인으로는 주지 않고 Keycloak 에서 따로 준다.
 */
public enum StaffRole {
    PRODUCT_MANAGER, ORDER_MANAGER, MEMBER_MANAGER, PARTNER
}
