package com.dh.auth.security;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import com.dh.auth.security.PasswordPolicyViolationException.Rule;

/**
 * 승인 전 가입 신청의 비밀번호 해시 (gateway#433). Keycloak 의 {@code pbkdf2-sha512} 와 같은 형식이라 승인할 때
 * 평문 없이 자격증명으로 그대로 옮길 수 있다.
 *
 * <p>해시로 옮기면 Keycloak 이 렐름 비밀번호 정책을 검사하지 못한다. 그래서 같은 정책
 * ({@code length(10) and notUsername}, ~/msa/keycloak/apply-password-policy.sh)을 {@link #create} 가 검사한다.
 */
public record PasswordHash(int iterations, String salt, String value) {

    static final int MIN_LENGTH = 10;
    private static final int ITERATIONS = 210_000;
    private static final int SALT_BYTES = 16;
    private static final int HASH_BITS = 512;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** @throws PasswordPolicyViolationException 비밀번호 정책 위반 */
    public static PasswordHash create(String username, String password) {
        if (password.length() < MIN_LENGTH) {
            throw new PasswordPolicyViolationException(Rule.MIN_LENGTH, MIN_LENGTH);
        }
        if (password.equalsIgnoreCase(username)) {
            throw new PasswordPolicyViolationException(Rule.NOT_USERNAME, null);
        }
        byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, HASH_BITS);
        try {
            byte[] hash = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512").generateSecret(spec).getEncoded();
            Base64.Encoder base64 = Base64.getEncoder();
            return new PasswordHash(ITERATIONS, base64.encodeToString(salt), base64.encodeToString(hash));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PBKDF2WithHmacSHA512 를 쓸 수 없다", e);
        } finally {
            spec.clearPassword();
        }
    }

    /** DB 에 저장할 한 줄. */
    public String serialize() {
        return iterations + ":" + salt + ":" + value;
    }

    public static PasswordHash parse(String serialized) {
        String[] parts = serialized.split(":", 3);
        return new PasswordHash(Integer.parseInt(parts[0]), parts[1], parts[2]);
    }

    /** Keycloak 사용자 생성 요청의 credentials 항목. base64 에는 JSON 에서 이스케이프할 글자가 없다. */
    Map<String, Object> toKeycloakCredential() {
        return Map.of(
                "type", "password",
                "credentialData", "{\"hashIterations\":" + iterations + ",\"algorithm\":\"pbkdf2-sha512\"}",
                "secretData", "{\"value\":\"" + value + "\",\"salt\":\"" + salt + "\"}");
    }

    @Override
    public String toString() {
        return "PasswordHash[***]";
    }
}
