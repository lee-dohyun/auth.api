package com.dh.auth.security;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

/**
 * auth.api는 더 이상 자체적으로 사용자를 저장하거나 JWT를 서명하지 않는다.
 * 로그인/회원가입 요청을 Keycloak(customer realm)으로 그대로 위임하고,
 * Keycloak이 발급한 토큰을 쿠키로 내려주는 얇은 어댑터 역할만 한다.
 */
@Component
public class KeycloakClient {

    private static final String ATTR_TOKEN = "emailVerificationToken";
    private static final String ATTR_EXPIRES_AT = "emailVerificationExpiresAt";
    private static final long VERIFICATION_TOKEN_TTL_MILLIS = 24L * 60 * 60 * 1000; // 24시간

    private static final String ATTR_RESET_TOKEN = "passwordResetToken";
    private static final String ATTR_RESET_EXPIRES_AT = "passwordResetExpiresAt";
    private static final long RESET_TOKEN_TTL_MILLIS = 60L * 60 * 1000; // 1시간

    /**
     * @param offline 「로그인 상태 유지」로 발급된 오프라인 토큰이면 true. 일반 세션 토큰은 30분 동안 쓰지 않으면
     *                만료되고, 오프라인 토큰은 갱신할 때마다 수명이 연장된다(gateway#445).
     */
    public record TokenResponse(
            String accessToken, long expiresInSeconds, String refreshToken, boolean offline) {
    }

    /** 로그인 시도 결과 — 비밀번호는 맞았지만 이메일 미인증이면 emailVerified=false로 구분한다. */
    public record LoginResult(boolean emailVerified, TokenResponse token) {
    }

    private final RestClient restClient;
    private final String realm;
    private final String clientId;
    private final String clientSecret;

    public KeycloakClient(
            @Value("${keycloak.url}") String keycloakUrl,
            @Value("${keycloak.realm}") String realm,
            @Value("${keycloak.client-id}") String clientId,
            @Value("${keycloak.client-secret}") String clientSecret) {
        this.restClient = RestClient.create(keycloakUrl);
        this.realm = realm;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    /**
     * 이메일/비밀번호를 Keycloak Direct Access Grant(Resource Owner Password)로 검증하고 토큰을 받는다.
     * emailVerified=false인 계정도 비밀번호만 맞으면 토큰 자체는 정상 발급됨(Keycloak은 ROPC에서
     * required action을 강제하지 않음) — 실제 로그인 허용 여부는 이 토큰과 별개로
     * Admin API로 emailVerified를 조회해서 컨트롤러가 판단한다.
     *
     * <p>rememberMe 면 {@code offline_access} 를 요청한다. 일반 세션은 렐름의 유휴 30분에 묶여 14일을 유지할 수 없다.
     */
    @SuppressWarnings("unchecked")
    public TokenResponse passwordGrant(String email, String password, boolean rememberMe) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "password");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("username", email);
        form.add("password", password);
        form.add("scope", rememberMe ? "openid profile email offline_access" : "openid profile email");

        Map<String, Object> body = restClient.post()
                .uri("/realms/{realm}/protocol/openid-connect/token", realm)
                .body(form)
                .retrieve()
                .body(Map.class);

        return toTokenResponse(body);
    }

    /**
     * REFRESH_TOKEN 쿠키로 새 액세스 토큰을 받는다.
     * Keycloak이 기본으로 리프레시 토큰을 회전(rotate)시켜 응답에 새 refresh_token을 함께
     * 내려주므로, 호출부는 반환된 TokenResponse의 refreshToken으로 쿠키를 갱신해야 한다.
     */
    @SuppressWarnings("unchecked")
    public TokenResponse refreshToken(String refreshToken) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("refresh_token", refreshToken);

        Map<String, Object> body = restClient.post()
                .uri("/realms/{realm}/protocol/openid-connect/token", realm)
                .body(form)
                .retrieve()
                .body(Map.class);

        return toTokenResponse(body);
    }

    private TokenResponse toTokenResponse(Map<String, Object> body) {
        String scope = (String) body.get("scope");
        return new TokenResponse(
                (String) body.get("access_token"),
                ((Number) body.get("expires_in")).longValue(),
                (String) body.get("refresh_token"),
                scope != null && List.of(scope.split(" ")).contains("offline_access"));
    }

    /** 리프레시 토큰이 속한 Keycloak 세션을 끝낸다. 이후 같은 세션의 토큰으로는 갱신할 수 없다(gateway#445). */
    public void logout(String refreshToken) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("refresh_token", refreshToken);

        restClient.post()
                .uri("/realms/{realm}/protocol/openid-connect/logout", realm)
                .body(form)
                .retrieve()
                .toBodilessEntity();
    }

    /**
     * 표준 OAuth2 인가 코드(Authorization Code) 흐름으로 토큰을 발급받는다. (간편 로그인 콜백용)
     */
    @SuppressWarnings("unchecked")
    public TokenResponse authorizationCodeGrant(String code, String redirectUri) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("code", code);
        form.add("redirect_uri", redirectUri);

        Map<String, Object> body = restClient.post()
                .uri("/realms/{realm}/protocol/openid-connect/token", realm)
                .body(form)
                .retrieve()
                .body(Map.class);

        return toTokenResponse(body);
    }

    /** 액세스 토큰으로 Keycloak /userinfo 엔드포인트를 호출하여 정보를 가져온다. */
    @SuppressWarnings("unchecked")
    public UserInfo userInfo(String accessToken) {
        Map<String, Object> info = restClient.get()
                .uri("/realms/{realm}/protocol/openid-connect/userinfo", realm)
                .header("Authorization", "Bearer " + accessToken)
                .retrieve()
                .body(Map.class);
        return new UserInfo(
                (String) info.get("sub"),
                (String) info.get("email"),
                (String) info.get("name"),
                Boolean.TRUE.equals(info.get("email_verified")));
    }

    /** auth-api-backend 서비스 계정(Client Credentials)으로 Admin API 호출용 토큰을 받는다. */
    @SuppressWarnings("unchecked")
    private String serviceAccountToken() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);

        Map<String, Object> body = restClient.post()
                .uri("/realms/{realm}/protocol/openid-connect/token", realm)
                .body(form)
                .retrieve()
                .body(Map.class);
        return (String) body.get("access_token");
    }

    /**
     * Keycloak Admin API로 사용자를 생성한다. 이메일 중복이면 true를 반환(호출부에서 409 처리).
     * 가입은 이메일 인증번호를 확인한 뒤에만 여기까지 오므로 emailVerified=true 로 만든다(auth.api#110).
     *
     * <p>계정 생성과 비밀번호 설정을 <b>두 번에 나눠</b> 부른다(gateway#327). Keycloak 22 는 생성 요청에
     * 비밀번호를 같이 실으면 정책 위반을 규칙 없이 "Password policy not met" 으로만 알려 주기 때문이다.
     * 비밀번호 설정이 실패하면 방금 만든 계정을 지워 예전의 "한 번에 생성" 과 같은 결과(계정 없음)로 되돌린다.
     *
     * @throws PasswordPolicyViolationException 렐름 비밀번호 정책 위반(계정은 남지 않는다)
     */
    public boolean createUser(String email, String name, String password) {
        String token = serviceAccountToken();

        Map<String, Object> user = Map.of(
                "username", email,
                "email", email,
                "firstName", name == null || name.isBlank() ? email : name,
                "enabled", true,
                "emailVerified", true);

        java.net.URI location;
        try {
            location = restClient.post()
                    .uri("/admin/realms/{realm}/users", realm)
                    .header("Authorization", "Bearer " + token)
                    .body(user)
                    .retrieve()
                    .toBodilessEntity()
                    .getHeaders()
                    .getLocation();
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().value() == 409) {
                return true;
            }
            throw e;
        }

        String userId = location != null
                ? location.getPath().substring(location.getPath().lastIndexOf('/') + 1)
                : (String) findUserByEmail(email, token).get("id");
        try {
            setPassword(token, userId, password);
        } catch (RuntimeException e) {
            deleteUserById(userId);
            throw e;
        }
        return false;
    }

    /**
     * 비밀번호 자격증명을 설정한다. 렐름 비밀번호 정책 위반(400)은 규칙이 구분된
     * {@link PasswordPolicyViolationException} 으로 바꾸고, 그 밖의 오류는 그대로 던진다.
     */
    private void setPassword(String token, String userId, String newPassword) {
        Map<String, Object> credential = Map.of(
                "type", "password",
                "value", newPassword,
                "temporary", false);
        try {
            restClient.put()
                    .uri("/admin/realms/{realm}/users/{id}/reset-password", realm, userId)
                    .header("Authorization", "Bearer " + token)
                    .body(credential)
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException e) {
            PasswordPolicyViolationException violation = PasswordPolicyViolationException.from(e);
            if (violation != null) {
                throw violation;
            }
            throw e;
        }
    }

    /** 방금 발급한(또는 재발급한) 이메일 인증 토큰. EmailVerificationService가 메일 본문에 넣는다. */
    public record VerificationToken(String token) {
    }

    /** 새 인증 토큰을 발급해서 사용자 attributes에 저장하고 반환한다 — 회원가입 직후, 또는 재발송 요청 시 사용. */
    public VerificationToken issueVerificationToken(String email) {
        String token = serviceAccountToken();
        Map<String, Object> user = findUserByEmail(email, token);
        String userId = (String) user.get("id");

        String verificationToken = UUID.randomUUID().toString();
        long expiresAt = Instant.now().toEpochMilli() + VERIFICATION_TOKEN_TTL_MILLIS;

        Map<String, Object> fields = Map.of(
                "attributes", Map.of(
                        ATTR_TOKEN, List.of(verificationToken),
                        ATTR_EXPIRES_AT, List.of(String.valueOf(expiresAt))));
        restClient.put()
                .uri("/admin/realms/{realm}/users/{id}", realm, userId)
                .header("Authorization", "Bearer " + token)
                .body(fields)
                .retrieve()
                .toBodilessEntity();

        return new VerificationToken(verificationToken);
    }

    /**
     * 이메일 인증 토큰을 검증한다. 일치 + 만료 전이면 emailVerified=true로 전환하고 true를 반환,
     * 그 외(사용자 없음/토큰 불일치/만료)는 false를 반환한다.
     */
    @SuppressWarnings("unchecked")
    public boolean verifyEmail(String email, String submittedToken) {
        String token = serviceAccountToken();
        Map<String, Object> user;
        try {
            user = findUserByEmail(email, token);
        } catch (IllegalStateException e) {
            return false;
        }
        String userId = (String) user.get("id");

        Map<String, Object> attributes = (Map<String, Object>) user.get("attributes");
        String storedToken = firstAttr(attributes, ATTR_TOKEN);
        String expiresAtRaw = firstAttr(attributes, ATTR_EXPIRES_AT);

        if (storedToken == null || !storedToken.equals(submittedToken)) {
            return false;
        }
        if (expiresAtRaw == null || Long.parseLong(expiresAtRaw) < Instant.now().toEpochMilli()) {
            return false;
        }

        Map<String, Object> fields = Map.of(
                "emailVerified", true,
                "attributes", Map.of());
        restClient.put()
                .uri("/admin/realms/{realm}/users/{id}", realm, userId)
                .header("Authorization", "Bearer " + token)
                .body(fields)
                .retrieve()
                .toBodilessEntity();
        return true;
    }

    /** 새 비밀번호 재설정 토큰을 발급해서 사용자 attributes에 저장한다. 존재하지 않는 이메일이면 예외. */
    public VerificationToken issuePasswordResetToken(String email) {
        String token = serviceAccountToken();
        Map<String, Object> user = findUserByEmail(email, token);
        String userId = (String) user.get("id");

        String resetToken = UUID.randomUUID().toString();
        long expiresAt = Instant.now().toEpochMilli() + RESET_TOKEN_TTL_MILLIS;

        Map<String, Object> fields = Map.of(
                "attributes", Map.of(
                        ATTR_RESET_TOKEN, List.of(resetToken),
                        ATTR_RESET_EXPIRES_AT, List.of(String.valueOf(expiresAt))));
        restClient.put()
                .uri("/admin/realms/{realm}/users/{id}", realm, userId)
                .header("Authorization", "Bearer " + token)
                .body(fields)
                .retrieve()
                .toBodilessEntity();

        return new VerificationToken(resetToken);
    }

    /**
     * 비밀번호 재설정 토큰을 검증하고, 일치+만료 전이면 새 비밀번호로 교체한다.
     * 그 외(사용자 없음/토큰 불일치/만료)는 false를 반환한다.
     */
    @SuppressWarnings("unchecked")
    public boolean resetPassword(String email, String submittedToken, String newPassword) {
        String token = serviceAccountToken();
        Map<String, Object> user;
        try {
            user = findUserByEmail(email, token);
        } catch (IllegalStateException e) {
            return false;
        }
        String userId = (String) user.get("id");

        Map<String, Object> attributes = (Map<String, Object>) user.get("attributes");
        String storedToken = firstAttr(attributes, ATTR_RESET_TOKEN);
        String expiresAtRaw = firstAttr(attributes, ATTR_RESET_EXPIRES_AT);

        if (storedToken == null || !storedToken.equals(submittedToken)) {
            return false;
        }
        if (expiresAtRaw == null || Long.parseLong(expiresAtRaw) < Instant.now().toEpochMilli()) {
            return false;
        }

        // 정책 위반이면 여기서 예외가 나고 아래 토큰 삭제까지 가지 않는다 — 같은 링크로 다시 시도할 수 있다.
        setPassword(token, userId, newPassword);

        // 비밀번호를 잊었거나 도용당해 바꾸는 경우이므로 14일짜리 로그인까지 모든 기기에서 끊는다(gateway#445).
        restClient.post()
                .uri("/admin/realms/{realm}/users/{id}/logout", realm, userId)
                .header("Authorization", "Bearer " + token)
                .retrieve()
                .toBodilessEntity();

        Map<String, Object> clearAttrs = Map.of("attributes", Map.of());
        restClient.put()
                .uri("/admin/realms/{realm}/users/{id}", realm, userId)
                .header("Authorization", "Bearer " + token)
                .body(clearAttrs)
                .retrieve()
                .toBodilessEntity();

        return true;
    }

    /**
     * 이름 + 가입일(yyyy-MM-dd)로 계정을 찾는다. 회원가입 시 이메일/이름/비밀번호 외의 식별 정보
     * (연락처 등)를 받지 않아 본인 확인 수단이 이 두 가지뿐이다 — 정확히 하나만 일치하면 그 이메일을,
     * 0개 또는 2개 이상 일치하면(동명이인 등, 식별 불가) empty를 반환한다.
     */
    @SuppressWarnings("unchecked")
    public java.util.Optional<String> findEmailByNameAndJoinDate(String name, String joinDate) {
        String token = serviceAccountToken();
        java.util.List<Map<String, Object>> users = restClient.get()
                .uri("/admin/realms/{realm}/users?firstName={name}&exact=true", realm, name)
                .header("Authorization", "Bearer " + token)
                .retrieve()
                .body(java.util.List.class);
        if (users == null) {
            return java.util.Optional.empty();
        }

        java.util.List<String> matches = users.stream()
                .filter(u -> {
                    Object created = u.get("createdTimestamp");
                    if (!(created instanceof Number)) {
                        return false;
                    }
                    String createdDate = java.time.Instant.ofEpochMilli(((Number) created).longValue())
                            .atZone(java.time.ZoneId.of("Asia/Seoul"))
                            .toLocalDate()
                            .toString();
                    return createdDate.equals(joinDate);
                })
                .map(u -> (String) u.get("email"))
                .toList();

        return matches.size() == 1 ? java.util.Optional.of(matches.get(0)) : java.util.Optional.empty();
    }

    /** 로그인 성공 로그(고객번호/이메일/고객명)에 필요한 최소 정보 + emailVerified 여부. */
    public record UserInfo(String id, String email, String name, boolean emailVerified) {
    }

    /** 이메일로 사용자를 조회해서 로그인 검사·로깅에 필요한 정보를 반환한다. */
    public UserInfo findUser(String email) {
        String token = serviceAccountToken();
        Map<String, Object> user = findUserByEmail(email, token);
        return new UserInfo(
                (String) user.get("id"),
                (String) user.get("email"),
                (String) user.get("firstName"),
                Boolean.TRUE.equals(user.get("emailVerified")));
    }

    @SuppressWarnings("unchecked")
    private String firstAttr(Map<String, Object> attributes, String key) {
        if (attributes == null) {
            return null;
        }
        Object value = attributes.get(key);
        if (value instanceof List<?> list && !list.isEmpty()) {
            return String.valueOf(list.get(0));
        }
        return null;
    }

    /** 이메일/이름/비밀번호 중 값이 있는 항목만 Keycloak Admin API로 갱신한다. */
    public com.dh.auth.dto.AuthDtos.MeResponse updateUser(
            String currentEmail, String newEmail, String newName, String newPassword) {
        String token = serviceAccountToken();
        Map<String, Object> user = findUserByEmail(currentEmail, token);
        String userId = (String) user.get("id");

        Map<String, Object> fields = new java.util.HashMap<>();
        if (newEmail != null && !newEmail.isBlank()) {
            fields.put("email", newEmail);
            fields.put("username", newEmail);
        }
        if (newName != null && !newName.isBlank()) {
            fields.put("firstName", newName);
        }
        if (!fields.isEmpty()) {
            restClient.put()
                    .uri("/admin/realms/{realm}/users/{id}", realm, userId)
                    .header("Authorization", "Bearer " + token)
                    .body(fields)
                    .retrieve()
                    .toBodilessEntity();
        }

        if (newPassword != null && !newPassword.isBlank()) {
            Map<String, Object> credential = Map.of(
                    "type", "password",
                    "value", newPassword,
                    "temporary", false);
            restClient.put()
                    .uri("/admin/realms/{realm}/users/{id}/reset-password", realm, userId)
                    .header("Authorization", "Bearer " + token)
                    .body(credential)
                    .retrieve()
                    .toBodilessEntity();
        }

        String finalEmail = (newEmail != null && !newEmail.isBlank()) ? newEmail : currentEmail;
        String finalName = (newName != null && !newName.isBlank()) ? newName : (String) user.get("firstName");
        return new com.dh.auth.dto.AuthDtos.MeResponse(finalEmail, finalName);
    }

    /**
     * Keycloak sub(불변 식별자)로 이메일/이름/비밀번호 중 값이 있는 항목만 갱신한다 (auth.api#82).
     * 이메일 조회 단계를 거치지 않으므로 소유자 키를 불변 sub 로 유지한다.
     */
    public com.dh.auth.dto.AuthDtos.MeResponse updateUserById(
            String userId,
            String currentEmail,
            String currentName,
            String newEmail,
            String newName,
            String newPassword) {
        String token = serviceAccountToken();

        // 비밀번호를 먼저 바꾼다(gateway#327): 정책 위반으로 거부될 때 이메일·이름만 바뀐 채 오류가 나는
        // 부분 반영을 막기 위해서다.
        if (newPassword != null && !newPassword.isBlank()) {
            setPassword(token, userId, newPassword);
        }

        Map<String, Object> fields = new java.util.HashMap<>();
        if (newEmail != null && !newEmail.isBlank()) {
            fields.put("email", newEmail);
            fields.put("username", newEmail);
        }
        if (newName != null && !newName.isBlank()) {
            fields.put("firstName", newName);
        }
        if (!fields.isEmpty()) {
            try {
                restClient.put()
                        .uri("/admin/realms/{realm}/users/{id}", realm, userId)
                        .header("Authorization", "Bearer " + token)
                        .body(fields)
                        .retrieve()
                        .toBodilessEntity();
            } catch (HttpClientErrorException.Conflict e) {
                // 이메일/username 중복 시 미처리 500 대신 409 Conflict 로 변환한다 (auth.api#117).
                throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 사용 중인 이메일입니다.", e);
            }
        }

        String finalEmail = (newEmail != null && !newEmail.isBlank()) ? newEmail : currentEmail;
        String finalName = (newName != null && !newName.isBlank()) ? newName : currentName;
        return new com.dh.auth.dto.AuthDtos.MeResponse(finalEmail, finalName);
    }

    /** Keycloak Admin API로 사용자를 완전히 삭제한다. */
    public void deleteUser(String email) {
        String token = serviceAccountToken();
        Map<String, Object> user = findUserByEmail(email, token);
        String userId = (String) user.get("id");

        restClient.delete()
                .uri("/admin/realms/{realm}/users/{id}", realm, userId)
                .header("Authorization", "Bearer " + token)
                .retrieve()
                .toBodilessEntity();
    }

    /**
     * Keycloak sub(불변 식별자)로 사용자를 삭제한다.
     *
     * <p>{@link #deleteUser(String)} 과 달리 이메일을 거치지 않는다. 관리자 삭제는 이메일이 아니라
     * sub 를 소유자 키로 쓰므로(캐논: 이메일은 변경 가능해 소유자 키로 쓰지 않는다) 조회 단계를
     * 생략할 수 있고, 같은 이메일이 여러 계정에 걸려 있어도 의도한 계정만 지워진다.
     *
     * @return 실제로 지웠으면 true, 이미 없었으면 false
     */
    public boolean deleteUserById(String userId) {
        String token = serviceAccountToken();
        try {
            restClient.delete()
                    .uri("/admin/realms/{realm}/users/{id}", realm, userId)
                    .header("Authorization", "Bearer " + token)
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (HttpClientErrorException.NotFound e) {
            return false;
        }
    }

    /** 관리 화면 목록에 필요한 최소 정보. */
    public record AdminUserSummary(
            String id, String email, String name, boolean emailVerified, boolean enabled, Long createdTimestamp) {
    }

    /**
     * 관리 화면용 사용자 목록. <b>members 테이블이 아니라 Keycloak 을 기준으로 나열한다</b> —
     * 회원가입이 중간에 실패해 Keycloak 에만 있고 로컬에 연동되지 않은 "좀비" 계정이 실제로 존재하며,
     * 그런 계정이야말로 관리자가 찾아서 지워야 하는 대상이기 때문이다.
     *
     * @param search 이메일/이름 부분 일치 검색어(null 이면 전체)
     */
    @SuppressWarnings("unchecked")
    public List<AdminUserSummary> listUsers(int first, int max, String search) {
        String token = serviceAccountToken();
        List<Map<String, Object>> users = restClient.get()
                .uri(uriBuilder -> {
                    uriBuilder.path("/admin/realms/{realm}/users")
                            .queryParam("first", first)
                            .queryParam("max", max);
                    if (search != null && !search.isBlank()) {
                        uriBuilder.queryParam("search", search);
                    }
                    return uriBuilder.build(realm);
                })
                .header("Authorization", "Bearer " + token)
                .retrieve()
                .body(List.class);
        if (users == null) {
            return List.of();
        }
        return users.stream().map(KeycloakClient::toSummary).toList();
    }

    /** 목록 페이징용 총 건수. */
    public int countUsers(String search) {
        String token = serviceAccountToken();
        Integer count = restClient.get()
                .uri(uriBuilder -> {
                    uriBuilder.path("/admin/realms/{realm}/users/count");
                    if (search != null && !search.isBlank()) {
                        uriBuilder.queryParam("search", search);
                    }
                    return uriBuilder.build(realm);
                })
                .header("Authorization", "Bearer " + token)
                .retrieve()
                .body(Integer.class);
        return count == null ? 0 : count;
    }

    /** sub 로 단건 조회. 없으면 empty. */
    @SuppressWarnings("unchecked")
    public java.util.Optional<AdminUserSummary> findUserById(String userId) {
        String token = serviceAccountToken();
        try {
            Map<String, Object> user = restClient.get()
                    .uri("/admin/realms/{realm}/users/{id}", realm, userId)
                    .header("Authorization", "Bearer " + token)
                    .retrieve()
                    .body(Map.class);
            return user == null ? java.util.Optional.empty() : java.util.Optional.of(toSummary(user));
        } catch (HttpClientErrorException.NotFound e) {
            return java.util.Optional.empty();
        }
    }

    private static AdminUserSummary toSummary(Map<String, Object> user) {
        Object created = user.get("createdTimestamp");
        return new AdminUserSummary(
                (String) user.get("id"),
                (String) user.get("email"),
                (String) user.get("firstName"),
                Boolean.TRUE.equals(user.get("emailVerified")),
                Boolean.TRUE.equals(user.get("enabled")),
                created instanceof Number n ? n.longValue() : null);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> findUserByEmail(String email, String token) {
        java.util.List<Map<String, Object>> users = restClient.get()
                .uri("/admin/realms/{realm}/users?email={email}&exact=true", realm, email)
                .header("Authorization", "Bearer " + token)
                .retrieve()
                .body(java.util.List.class);
        if (users == null || users.isEmpty()) {
            throw new IllegalStateException("사용자를 찾을 수 없음: " + email);
        }
        return users.get(0);
    }
}
