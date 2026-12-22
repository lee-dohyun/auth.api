package com.dh.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.dh.auth.security.PasswordPolicyViolationException.Rule;

/**
 * 실제 Keycloak 에 비밀번호 정책을 켜고, 정책 위반 400 이 규칙별로 구분된 예외로 바뀌는지 확인한다(gateway#327).
 *
 * <p>목으로는 검증이 성립하지 않는다 — Keycloak 22 는 사용자 생성(POST /users) 에서는 규칙 없이
 * {@code {"errorMessage":"Password policy not met"}} 만 주고, 비밀번호 설정(reset-password)에서만
 * {@code invalidPasswordMinLengthMessage} 같은 규칙 코드를 준다(2026-12-18 실측, 26.8.2 는 둘 다 규칙 코드).
 * 이 응답 모양 차이가 구현(생성과 비밀번호 설정을 나눈 이유)의 근거라, 실제 서버로만 고정할 수 있다.
 *
 * <p>정책 값은 운영 적용 스크립트(~/msa/keycloak/apply-password-policy.sh)의 기본값과 같다.
 * 운영 Keycloak 버전을 올리면 아래 이미지 태그도 같이 올릴 것.
 */
@Testcontainers
class KeycloakPasswordPolicyIntegrationTest {

    private static final String KEYCLOAK_IMAGE = "quay.io/keycloak/keycloak:22.0.5";
    private static final String POLICY = "length(10) and notUsername";
    private static final String CLIENT_ID = "auth-api-backend";
    private static final String CLIENT_SECRET = "test-secret";

    @Container
    static final GenericContainer<?> keycloak = new GenericContainer<>(KEYCLOAK_IMAGE)
            .withEnv("KEYCLOAK_ADMIN", "admin")
            .withEnv("KEYCLOAK_ADMIN_PASSWORD", "admin")
            .withCommand("start-dev")
            .withExposedPorts(8080)
            .waitingFor(Wait.forHttp("/realms/master").forStatusCode(200))
            .withStartupTimeout(Duration.ofMinutes(3));

    private static KeycloakClient withPolicy;
    private static KeycloakClient withoutPolicy;
    private static RestClient admin;

    @BeforeAll
    static void setUpRealms() {
        String baseUrl = "http://" + keycloak.getHost() + ":" + keycloak.getMappedPort(8080);
        admin = RestClient.builder()
                .baseUrl(baseUrl)
                .defaultHeader("Authorization", "Bearer " + awaitAdminToken(baseUrl))
                .build();
        createRealm("customer-policy", POLICY);
        createRealm("customer-nopolicy", null);
        withPolicy = new KeycloakClient(baseUrl, "customer-policy", CLIENT_ID, CLIENT_SECRET);
        withoutPolicy = new KeycloakClient(baseUrl, "customer-nopolicy", CLIENT_ID, CLIENT_SECRET);
    }

    @Test
    @DisplayName("정책이 꺼진 렐름: 짧은 비밀번호 가입이 지금처럼 그대로 통과하고 로그인된다")
    void 정책_꺼짐_현재_동작_유지() {
        assertThat(withoutPolicy.createUser("short@example.com", "짧은", "short1")).isFalse();
        assertThat(withoutPolicy.passwordGrant("short@example.com", "short1").accessToken()).isNotBlank();
    }

    @Test
    @DisplayName("가입: 최소 길이 위반은 MIN_LENGTH(10) 으로 구분되고 Keycloak 에 계정이 남지 않는다")
    void 가입_최소길이_위반() {
        assertThatThrownBy(() -> withPolicy.createUser("len@example.com", "길이", "short1"))
                .isInstanceOfSatisfying(PasswordPolicyViolationException.class, e -> {
                    assertThat(e.getRule()).isEqualTo(Rule.MIN_LENGTH);
                    assertThat(e.getMinLength()).isEqualTo(10);
                });
        assertThat(userCount("customer-policy", "len@example.com")).isZero();
    }

    @Test
    @DisplayName("가입: 아이디(이메일)와 같은 비밀번호는 NOT_USERNAME 으로 구분되고 계정이 남지 않는다")
    void 가입_아이디와_같은_비밀번호() {
        String email = "sameasname@example.com";
        assertThatThrownBy(() -> withPolicy.createUser(email, "같음", email))
                .isInstanceOfSatisfying(PasswordPolicyViolationException.class,
                        e -> assertThat(e.getRule()).isEqualTo(Rule.NOT_USERNAME));
        assertThat(userCount("customer-policy", email)).isZero();
    }

    @Test
    @DisplayName("가입: 정책을 만족하면 계정이 만들어지고 그 비밀번호로 로그인된다")
    void 가입_정책_만족() {
        assertThat(withPolicy.createUser("ok@example.com", "통과", "longenough1")).isFalse();
        assertThat(withPolicy.passwordGrant("ok@example.com", "longenough1").accessToken()).isNotBlank();
        // 같은 이메일 재가입은 기존처럼 중복(true)으로 알린다.
        assertThat(withPolicy.createUser("ok@example.com", "통과", "longenough1")).isTrue();
    }

    @Test
    @DisplayName("내 정보 수정: 비밀번호 위반이면 이름도 바뀌지 않는다(부분 반영 없음)")
    void 내정보_수정_비밀번호_위반() {
        String email = "me@example.com";
        withPolicy.createUser(email, "원래이름", "longenough1");
        String userId = withPolicy.findUser(email).id();

        assertThatThrownBy(() -> withPolicy.updateUserById(userId, email, "원래이름", null, "새이름", "short1"))
                .isInstanceOfSatisfying(PasswordPolicyViolationException.class,
                        e -> assertThat(e.getRule()).isEqualTo(Rule.MIN_LENGTH));
        assertThat(withPolicy.findUser(email).name()).isEqualTo("원래이름");
        assertThat(withPolicy.passwordGrant(email, "longenough1").accessToken()).isNotBlank();
    }

    @Test
    @DisplayName("비밀번호 재설정: 위반이면 구분된 예외가 나고 재설정 토큰은 남아 다시 시도할 수 있다")
    void 재설정_위반_후_재시도() {
        String email = "reset@example.com";
        withPolicy.createUser(email, "재설정", "longenough1");
        String token = withPolicy.issuePasswordResetToken(email).token();

        assertThatThrownBy(() -> withPolicy.resetPassword(email, token, email))
                .isInstanceOfSatisfying(PasswordPolicyViolationException.class,
                        e -> assertThat(e.getRule()).isEqualTo(Rule.NOT_USERNAME));

        assertThat(withPolicy.resetPassword(email, token, "anotherlong2")).isTrue();
        assertThat(withPolicy.passwordGrant(email, "anotherlong2").accessToken()).isNotBlank();
    }

    // ---- 테스트용 Keycloak 준비 ----

    /**
     * 관리자 로그인이 될 때까지 기다린다. Keycloak 은 HTTP 를 연 <b>뒤에</b> 부트스트랩 관리자를 만들어서,
     * {@code /realms/master} 가 200 이어도 잠깐 401(user_not_found)이 난다(2026-12-22 실측, auth.api#99).
     * 401 만 재시도하고 다른 오류는 바로 실패시킨다.
     */
    private static String awaitAdminToken(String baseUrl) {
        return await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(200))
                .ignoreException(HttpClientErrorException.Unauthorized.class)
                .until(() -> adminToken(baseUrl), token -> token != null);
    }

    @SuppressWarnings("unchecked")
    private static String adminToken(String baseUrl) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "password");
        form.add("client_id", "admin-cli");
        form.add("username", "admin");
        form.add("password", "admin");
        Map<String, Object> body = RestClient.create(baseUrl).post()
                .uri("/realms/master/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(Map.class);
        return (String) body.get("access_token");
    }

    /** 운영 customer 렐름과 같은 모양: ROPC + 서비스 계정(manage-users) 을 가진 기밀 클라이언트. */
    @SuppressWarnings("unchecked")
    private static void createRealm(String realm, String policy) {
        Map<String, Object> realmRep = new java.util.HashMap<>(Map.of("realm", realm, "enabled", true));
        if (policy != null) {
            realmRep.put("passwordPolicy", policy);
        }
        admin.post().uri("/admin/realms").body(realmRep).retrieve().toBodilessEntity();

        admin.post().uri("/admin/realms/{realm}/clients", realm)
                .body(Map.of(
                        "clientId", CLIENT_ID,
                        "enabled", true,
                        "publicClient", false,
                        "secret", CLIENT_SECRET,
                        "directAccessGrantsEnabled", true,
                        "serviceAccountsEnabled", true,
                        "standardFlowEnabled", false))
                .retrieve().toBodilessEntity();

        List<Map<String, Object>> clients = admin.get()
                .uri("/admin/realms/{realm}/clients?clientId={c}", realm, CLIENT_ID)
                .retrieve().body(List.class);
        String clientUuid = (String) clients.get(0).get("id");
        Map<String, Object> serviceUser = admin.get()
                .uri("/admin/realms/{realm}/clients/{id}/service-account-user", realm, clientUuid)
                .retrieve().body(Map.class);

        List<Map<String, Object>> rm = admin.get()
                .uri("/admin/realms/{realm}/clients?clientId=realm-management", realm)
                .retrieve().body(List.class);
        String rmUuid = (String) rm.get(0).get("id");
        List<Map<String, Object>> roles = admin.get()
                .uri("/admin/realms/{realm}/clients/{id}/roles", realm, rmUuid)
                .retrieve().body(List.class);
        List<Map<String, Object>> wanted = roles.stream()
                .filter(r -> List.of("manage-users", "view-users", "query-users").contains(r.get("name")))
                .toList();
        admin.post()
                .uri("/admin/realms/{realm}/users/{id}/role-mappings/clients/{client}",
                        realm, serviceUser.get("id"), rmUuid)
                .body(wanted)
                .retrieve().toBodilessEntity();
    }

    @SuppressWarnings("unchecked")
    private static int userCount(String realm, String email) {
        List<Object> users = admin.get()
                .uri("/admin/realms/{realm}/users?email={email}&exact=true", realm, email)
                .retrieve().body(List.class);
        return users == null ? 0 : users.size();
    }
}
