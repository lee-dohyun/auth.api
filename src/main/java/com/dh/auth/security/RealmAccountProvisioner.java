package com.dh.auth.security;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * 승인된 가입 신청의 계정을 Keycloak 렐름에 만든다 (gateway#433). 고객 렐름은 {@link KeycloakClient} 가 맡는다.
 */
public class RealmAccountProvisioner {

    public record Account(String id, String username, Map<String, List<String>> attributes) {
    }

    private final RestClient restClient;
    private final String realm;
    private final String clientId;
    private final String clientSecret;

    public RealmAccountProvisioner(String keycloakUrl, String realm, String clientId, String clientSecret) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        this.restClient = RestClient.builder().baseUrl(keycloakUrl).requestFactory(requestFactory).build();
        this.realm = realm;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    /**
     * 비밀번호 해시를 그대로 옮겨 계정을 만든다. 이메일은 인증번호로 확인한 주소라 emailVerified=true 다.
     *
     * @return 만들었으면 true, 같은 아이디나 이메일의 계정이 이미 있으면 false
     */
    public boolean createAccount(
            String email, String displayName, Map<String, List<String>> attributes, PasswordHash passwordHash) {
        try {
            restClient.post()
                    .uri("/admin/realms/{realm}/users", realm)
                    .header("Authorization", "Bearer " + serviceAccountToken())
                    .body(Map.of(
                            "username", email,
                            "email", email,
                            "emailVerified", true,
                            "enabled", true,
                            "firstName", displayName,
                            "attributes", attributes,
                            "credentials", List.of(passwordHash.toKeycloakCredential())))
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (HttpClientErrorException.Conflict e) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    public Optional<Account> findByUsername(String username) {
        List<Map<String, Object>> users = restClient.get()
                .uri("/admin/realms/{realm}/users?username={username}&exact=true", realm, username)
                .header("Authorization", "Bearer " + serviceAccountToken())
                .retrieve()
                .body(List.class);
        return users == null ? Optional.empty() : users.stream().findFirst().map(u -> new Account(
                (String) u.get("id"),
                (String) u.get("username"),
                (Map<String, List<String>>) u.getOrDefault("attributes", Map.of())));
    }

    private String serviceAccountToken() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        Map<?, ?> body = restClient.post()
                .uri("/realms/{realm}/protocol/openid-connect/token", realm)
                .body(form)
                .retrieve()
                .body(Map.class);
        return (String) body.get("access_token");
    }
}
