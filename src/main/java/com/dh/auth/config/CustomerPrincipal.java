package com.dh.auth.config;

/**
 * Keycloak {@code customer} realm JWT 재검증으로 확인된 회원 주체 (auth.api#82).
 *
 * <p>소유자 식별 키는 반드시 불변 식별자인 {@code userId}(Keycloak {@code sub})만 사용한다.
 * {@code email}·{@code name} 은 표시나 Keycloak 프로필 동기화 보조용이며 소유자 키로 쓰지 않는다.
 */
public record CustomerPrincipal(String userId, String email, String name) {
}
