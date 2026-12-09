package com.dh.auth.config;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

/**
 * Keycloak {@code customer} realm 의 JWT 서명·만료·issuer 를 백엔드에서 직접 재검증한다 (auth.api#82).
 *
 * <p>게이트웨이 주입 헤더({@code X-User-Id}/{@code X-User-Email})만 신뢰하면 클러스터 내부 경유
 * 호출에서 헤더 위조로 타인의 회원 정보·배송지·탈퇴 API 를 호출할 수 있다. {@code order.api} 의
 * {@code CustomerJwtVerifier} 와 동일하게 Nimbus JOSE + JWKS 로 토큰을 직접 검증해
 * 불변 식별자({@code sub})를 추출한다.
 *
 * <p>토큰은 게이트웨이가 주입한 {@code Authorization: Bearer ...} 헤더를 우선 사용하고,
 * 없을 경우 브라우저 쿠키 {@code ACCESS_TOKEN} 으로 폴백한다.
 */
@Component
public class CustomerJwtVerifier {

    private final String expectedIssuer;
    private final String jwksUri;
    private final HttpClient httpClient;
    private final Map<String, RSAKey> keyCache = new ConcurrentHashMap<>();

    @Autowired
    public CustomerJwtVerifier(
            @Value("${keycloak.url:http://keycloak-service.keycloak.svc.cluster.local}") String keycloakUrl,
            @Value("${keycloak.realm:customer}") String realm,
            @Value("${keycloak.customer-realm-issuer:https://keycloak.posselect.com/realms/customer}") String expectedIssuer) {
        this(keycloakUrl + "/realms/" + realm + "/protocol/openid-connect/certs",
                expectedIssuer,
                HttpClient.newHttpClient());
    }

    /** 테스트용 생성자: 로컬 JWKS 엔드포인트 또는 커스텀 HttpClient 주입. */
    CustomerJwtVerifier(String jwksUri, String expectedIssuer, HttpClient httpClient) {
        this.jwksUri = jwksUri;
        this.expectedIssuer = expectedIssuer;
        this.httpClient = httpClient;
    }

    /**
     * {@code Authorization: Bearer ...} 헤더 또는 {@code ACCESS_TOKEN} 쿠키에서 토큰을 꺼내 검증한다.
     * 유효하면 {@link CustomerPrincipal}, 없거나 서명·만료·issuer 불일치면 {@code null}.
     */
    public CustomerPrincipal verifyRequest(String authorizationHeader, String accessTokenCookie) {
        String token = extractBearer(authorizationHeader);
        if (token == null) {
            token = (accessTokenCookie != null && !accessTokenCookie.isBlank()) ? accessTokenCookie.trim() : null;
        }
        return verify(token);
    }

    /** 원시 JWT(또는 {@code Bearer ...})를 검증해 {@link CustomerPrincipal} 을 돌려준다. */
    public CustomerPrincipal verify(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return null;
        }
        String token = rawToken.startsWith("Bearer ") ? rawToken.substring(7).trim() : rawToken.trim();
        if (token.isEmpty()) {
            return null;
        }
        try {
            SignedJWT signedJwt = SignedJWT.parse(token);
            String kid = signedJwt.getHeader().getKeyID();
            if (kid == null || kid.isBlank()) {
                return null;
            }
            RSAKey rsaKey = resolveKey(kid);
            if (rsaKey == null || !signedJwt.verify(new RSASSAVerifier(rsaKey.toRSAPublicKey()))) {
                return null;
            }
            JWTClaimsSet claims = signedJwt.getJWTClaimsSet();
            if (claims.getExpirationTime() == null || claims.getExpirationTime().before(new Date())) {
                return null;
            }
            if (!expectedIssuer.equals(claims.getIssuer())) {
                return null;
            }
            String sub = claims.getSubject();
            if (sub == null || sub.isBlank()) {
                return null;
            }
            String email = claims.getStringClaim("email");
            String name = claims.getStringClaim("name");
            return new CustomerPrincipal(sub, email, name);
        } catch (Exception e) {
            return null;
        }
    }

    private String extractBearer(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            return null;
        }
        String token = authorizationHeader.substring(7).trim();
        return token.isEmpty() ? null : token;
    }

    private RSAKey resolveKey(String kid) throws Exception {
        RSAKey cached = keyCache.get(kid);
        if (cached != null) {
            return cached;
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(jwksUri))
                .timeout(Duration.ofSeconds(3))
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return null;
        }
        JWKSet jwkSet = JWKSet.parse(response.body());
        if (!(jwkSet.getKeyByKeyId(kid) instanceof RSAKey rsaKey)) {
            return null;
        }
        keyCache.put(kid, rsaKey);
        return rsaKey;
    }
}
