package com.dh.auth.security;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * 통합 테스트가 같이 쓰는 실제 Keycloak. 부팅이 느려(부하가 높은 서버에서 약 4분, 2026-12-26 실측) 클래스마다
 * 띄우지 않고 한 번만 띄운다. 테스트끼리는 렐름을 나눠 섞이지 않게 한다.
 *
 * <p>운영 Keycloak 버전을 올리면 이미지 태그도 같이 올릴 것.
 */
final class KeycloakTestServer {

    private static final String CLIENT_ID = "auth-api-backend";
    private static final String CLIENT_SECRET = "test-secret";

    private static final GenericContainer<?> KEYCLOAK =
            new GenericContainer<>("quay.io/keycloak/keycloak:22.0.5")
                    .withEnv("KEYCLOAK_ADMIN", "admin")
                    .withEnv("KEYCLOAK_ADMIN_PASSWORD", "admin")
                    .withCommand("start-dev")
                    .withExposedPorts(8080)
                    .waitingFor(Wait.forHttp("/realms/master").forStatusCode(200)
                            .withStartupTimeout(Duration.ofMinutes(8)));
    private static final String BASE_URL;
    private static final RestClient ADMIN;

    static {
        KEYCLOAK.start();
        // 로컬은 Ryuk 을 끄고 돌리므로 직접 지운다.
        Runtime.getRuntime().addShutdownHook(new Thread(KEYCLOAK::stop));
        BASE_URL = "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080);
        ADMIN = RestClient.builder()
                .baseUrl(BASE_URL)
                .requestInterceptor((request, body, execution) -> {
                    // 관리자 토큰은 1분이면 만료되므로 요청마다 받는다.
                    request.getHeaders().setBearerAuth(awaitAdminToken(BASE_URL));
                    return execution.execute(request, body);
                })
                .build();
    }

    private KeycloakTestServer() {
    }

    static RestClient admin() {
        return ADMIN;
    }

    static KeycloakClient client(String realm) {
        return new KeycloakClient(BASE_URL, realm, CLIENT_ID, CLIENT_SECRET);
    }

    static RealmAccountProvisioner provisioner(String realm) {
        return new RealmAccountProvisioner(BASE_URL, realm, CLIENT_ID, CLIENT_SECRET);
    }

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
    static void createRealm(String realm, Map<String, Object> settings) {
        Map<String, Object> realmRep = new java.util.HashMap<>(Map.of("realm", realm, "enabled", true));
        realmRep.putAll(settings);
        ADMIN.post().uri("/admin/realms").body(realmRep).retrieve().toBodilessEntity();

        ADMIN.post().uri("/admin/realms/{realm}/clients", realm)
                .body(Map.of(
                        "clientId", CLIENT_ID,
                        "enabled", true,
                        "publicClient", false,
                        "secret", CLIENT_SECRET,
                        "directAccessGrantsEnabled", true,
                        "serviceAccountsEnabled", true,
                        "standardFlowEnabled", false))
                .retrieve().toBodilessEntity();

        List<Map<String, Object>> clients = ADMIN.get()
                .uri("/admin/realms/{realm}/clients?clientId={c}", realm, CLIENT_ID)
                .retrieve().body(List.class);
        String clientUuid = (String) clients.get(0).get("id");
        Map<String, Object> serviceUser = ADMIN.get()
                .uri("/admin/realms/{realm}/clients/{id}/service-account-user", realm, clientUuid)
                .retrieve().body(Map.class);

        List<Map<String, Object>> rm = ADMIN.get()
                .uri("/admin/realms/{realm}/clients?clientId=realm-management", realm)
                .retrieve().body(List.class);
        String rmUuid = (String) rm.get(0).get("id");
        List<Map<String, Object>> roles = ADMIN.get()
                .uri("/admin/realms/{realm}/clients/{id}/roles", realm, rmUuid)
                .retrieve().body(List.class);
        List<Map<String, Object>> wanted = roles.stream()
                .filter(r -> List.of("manage-users", "view-users", "query-users").contains(r.get("name")))
                .toList();
        ADMIN.post()
                .uri("/admin/realms/{realm}/users/{id}/role-mappings/clients/{client}",
                        realm, serviceUser.get("id"), rmUuid)
                .body(wanted)
                .retrieve().toBodilessEntity();
    }

    static void createRealmRole(String realm, String name) {
        ADMIN.post().uri("/admin/realms/{realm}/roles", realm).body(Map.of("name", name))
                .retrieve().toBodilessEntity();
    }

    @SuppressWarnings("unchecked")
    static List<String> realmRolesOf(String realm, String userId) {
        List<Map<String, Object>> roles = ADMIN.get()
                .uri("/admin/realms/{realm}/users/{id}/role-mappings/realm", realm, userId)
                .retrieve().body(List.class);
        return roles.stream().map(r -> (String) r.get("name")).toList();
    }
}
