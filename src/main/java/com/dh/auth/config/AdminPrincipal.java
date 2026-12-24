package com.dh.auth.config;

import java.util.Set;

/**
 * Keycloak {@code staff} realm 토큰에서 뽑아낸 관리자 신원.
 *
 * <p>이 객체가 존재한다는 것은 "staff realm 의 유효한 토큰"이라는 뜻일 뿐,
 * 무엇을 해도 된다는 뜻이 아니다 — 역할 검사는 {@link #hasAnyRole(String...)} 로 따로 한다.
 */
public record AdminPrincipal(String subject, String email, Set<String> roles) {

    /** 기존 테스트·호출부 호환용 생성자(subject 미지정 시 email 로 대체). */
    public AdminPrincipal(String email, Set<String> roles) {
        this(email, email, roles);
    }

    /** 모든 관리 기능을 쓸 수 있는 상위 역할. 개별 역할 검사에서 항상 통과한다. */
    public static final String SYSTEM_ADMIN = "SYSTEM_ADMIN";

    /** 감사 기록에 남길 행위자 식별자(Keycloak 불변 sub 우선). */
    public String actorId() {
        if (subject != null && !subject.isBlank()) {
            return subject;
        }
        return email != null && !email.isBlank() ? email : "unknown";
    }

    public boolean hasAnyRole(String... candidates) {
        if (roles.contains(SYSTEM_ADMIN)) {
            return true;
        }
        for (String candidate : candidates) {
            if (roles.contains(candidate)) {
                return true;
            }
        }
        return false;
    }
}
