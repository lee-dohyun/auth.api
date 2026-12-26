package com.dh.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;

import com.dh.auth.security.KeycloakClient.TokenResponse;

/**
 * 로그인 유지 기간과 로그아웃을 실제 Keycloak 으로 확인한다(gateway#445).
 *
 * <p>30분을 기다리지 않으려고 유휴 시간만 5초로 줄인 렐름을 쓴다. 나머지는 운영 customer 렐름의 값과 같다
 * (액세스 토큰 5분, 리프레시 토큰 폐기 안 함).
 */
class KeycloakLoginSessionIntegrationTest {

    private static final int IDLE_SECONDS = 5;
    private static final String PASSWORD = "longenough1";

    private static KeycloakClient client;

    @BeforeAll
    static void setUpRealm() {
        KeycloakTestServer.createRealm("customer-session", Map.of(
                "accessTokenLifespan", 300,
                "ssoSessionIdleTimeout", IDLE_SECONDS,
                "revokeRefreshToken", false));
        client = KeycloakTestServer.client("customer-session");
    }

    private static TokenResponse login(String email, boolean rememberMe) {
        client.createUser(email, "회원", PASSWORD);
        return client.passwordGrant(email, PASSWORD, rememberMe);
    }

    private static void assertRejected(String refreshToken) {
        assertThatThrownBy(() -> client.refreshToken(refreshToken))
                .isInstanceOf(HttpClientErrorException.BadRequest.class);
    }

    @Test
    @DisplayName("유지 끔: 쓰는 동안은 유휴 시간을 넘겨도 이어지고, 멈추면 유휴 시간 뒤에 갱신이 거절된다")
    void 일반_로그인은_마지막_사용부터_센다() throws InterruptedException {
        TokenResponse token = login("session@example.com", false);
        assertThat(token.offline()).isFalse();

        for (int i = 0; i < 4; i++) { // 합계 8초 > 유휴 5초
            Thread.sleep(2_000);
            token = client.refreshToken(token.refreshToken());
        }

        String last = token.refreshToken();
        Thread.sleep((IDLE_SECONDS + 1) * 1_000L);
        assertRejected(last);
    }

    @Test
    @DisplayName("유지 켬: 일반 로그인의 유휴 시간이 지나도 갱신되고, 갱신한 토큰도 유지 상태다")
    void 유지_로그인은_유휴_시간에_묶이지_않는다() throws InterruptedException {
        TokenResponse token = login("remember@example.com", true);
        assertThat(token.offline()).isTrue();

        Thread.sleep((IDLE_SECONDS + 1) * 1_000L);

        assertThat(client.refreshToken(token.refreshToken()).offline()).isTrue();
    }

    @Test
    @DisplayName("여러 탭이 같은 토큰으로 갱신해도 모두 성공한다")
    void 같은_토큰으로_여러_번_갱신() {
        TokenResponse token = login("tabs@example.com", true);

        TokenResponse first = client.refreshToken(token.refreshToken());
        TokenResponse second = client.refreshToken(token.refreshToken());

        assertThat(client.refreshToken(first.refreshToken()).accessToken()).isNotBlank();
        assertThat(client.refreshToken(second.refreshToken()).accessToken()).isNotBlank();
    }

    @Test
    @DisplayName("로그아웃하면 그 로그인에서 나온 예전 토큰까지 모두 거절된다")
    void 로그아웃_뒤_갱신_거절() {
        for (boolean rememberMe : new boolean[] {false, true}) {
            TokenResponse old = login("logout-" + rememberMe + "@example.com", rememberMe);
            TokenResponse current = client.refreshToken(old.refreshToken());

            client.logout(current.refreshToken());

            assertRejected(current.refreshToken());
            assertRejected(old.refreshToken());
        }
    }

    @Test
    @DisplayName("비밀번호를 재설정하면 유지 로그인도 끊기고, 새 비밀번호로는 바로 로그인해 유지된다")
    void 비밀번호_재설정은_모든_로그인을_끊는다() throws InterruptedException {
        String email = "reset@example.com";
        TokenResponse remembered = login(email, true);
        TokenResponse session = client.passwordGrant(email, PASSWORD, false);
        Thread.sleep(1_100); // Keycloak 은 초 단위로 "이 시각 이전 발급분"을 무효로 한다.

        assertThat(client.resetPassword(email, client.issuePasswordResetToken(email).token(), "anotherlong2")).isTrue();

        assertRejected(remembered.refreshToken());
        assertRejected(session.refreshToken());
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            TokenResponse again = client.passwordGrant(email, "anotherlong2", true);
            assertThat(client.refreshToken(again.refreshToken()).offline()).isTrue();
        });
    }
}
