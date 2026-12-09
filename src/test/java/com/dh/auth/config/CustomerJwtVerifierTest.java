package com.dh.auth.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Date;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

/** CustomerJwtVerifier 의 서명·만료·issuer·sub 검증 규칙을 고정한다 (auth.api#82). */
class CustomerJwtVerifierTest {

    private static final String ISSUER = "https://keycloak.posselect.com/realms/customer";
    private static RSAKey rsaKey;
    private static RSAKey otherKey;

    @BeforeAll
    static void initKeys() throws Exception {
        rsaKey = new RSAKeyGenerator(2048).keyID("kid-1").generate();
        otherKey = new RSAKeyGenerator(2048).keyID("kid-1").generate();
    }

    @SuppressWarnings("unchecked")
    private CustomerJwtVerifier newVerifier() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new JWKSet(rsaKey.toPublicJWK()).toString());
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        return new CustomerJwtVerifier("http://keycloak.local/certs", ISSUER, httpClient);
    }

    private String sign(RSAKey key, String sub, String issuer, Date exp) throws Exception {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .expirationTime(exp)
                .claim("email", "user@posselect.com")
                .claim("name", "홍길동");
        if (sub != null) {
            builder.subject(sub);
        }
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                builder.build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    @Test
    @DisplayName("유효한 Bearer 토큰은 sub/email/name 을 추출한다")
    void 유효한_Bearer_토큰() throws Exception {
        String token = sign(rsaKey, "sub-123", ISSUER, new Date(System.currentTimeMillis() + 60_000));
        CustomerPrincipal p = newVerifier().verifyRequest("Bearer " + token, null);
        assertThat(p).isEqualTo(new CustomerPrincipal("sub-123", "user@posselect.com", "홍길동"));
    }

    @Test
    @DisplayName("Authorization 헤더가 없으면 ACCESS_TOKEN 쿠키로 검증한다")
    void 쿠키_폴백_검증() throws Exception {
        String token = sign(rsaKey, "sub-cookie", ISSUER, new Date(System.currentTimeMillis() + 60_000));
        CustomerPrincipal p = newVerifier().verifyRequest(null, token);
        assertThat(p).isNotNull();
        assertThat(p.userId()).isEqualTo("sub-cookie");
    }

    @Test
    @DisplayName("만료·다른 issuer·서명 불일치·sub 누락 토큰은 모두 null 로 거부한다")
    void 무효_토큰_거부() throws Exception {
        CustomerJwtVerifier verifier = newVerifier();
        String expired = sign(rsaKey, "sub-1", ISSUER, new Date(System.currentTimeMillis() - 10_000));
        String wrongIssuer = sign(rsaKey, "sub-1", "https://evil.example/realms/customer",
                new Date(System.currentTimeMillis() + 60_000));
        String wrongSig = sign(otherKey, "sub-1", ISSUER, new Date(System.currentTimeMillis() + 60_000));
        String missingSub = sign(rsaKey, null, ISSUER, new Date(System.currentTimeMillis() + 60_000));

        assertThat(verifier.verify(expired)).isNull();
        assertThat(verifier.verify(wrongIssuer)).isNull();
        assertThat(verifier.verify(wrongSig)).isNull();
        assertThat(verifier.verify(missingSub)).isNull();
        assertThat(verifier.verifyRequest(null, null)).isNull();
        assertThat(verifier.verify("not-a-jwt")).isNull();
    }
}
