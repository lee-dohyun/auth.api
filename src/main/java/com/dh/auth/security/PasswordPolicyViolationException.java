package com.dh.auth.security;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.web.client.HttpClientErrorException;

/**
 * Keycloak 렐름의 비밀번호 정책(passwordPolicy)을 어겨 비밀번호 설정이 거부됐다(gateway#327).
 *
 * <p>Keycloak 은 이 경우 400 을 준다. 그대로 두면 RestClient 예외가 컨트롤러 밖으로 새어 500 이 되므로,
 * 어떤 규칙을 어겼는지만 뽑아 이 예외로 바꾸고 {@code PasswordPolicyExceptionHandler} 가 4xx 로 매핑한다.
 *
 * <p>응답 모양(2026-12-18 실측):
 * <ul>
 *   <li>비밀번호 설정(PUT .../reset-password): 22.0.5·26.8.2 모두
 *       {@code {"error":"invalidPasswordMinLengthMessage","error_description":"Invalid password: minimum length 10."}}</li>
 *   <li>사용자 생성(POST /users, credentials 포함): 22.0.5 는 {@code {"errorMessage":"Password policy not met"}} 뿐이라
 *       규칙을 알 수 없다(26.8.2 는 위와 같은 규칙 코드). 그래서 {@link KeycloakClient#createUser} 는 생성과
 *       비밀번호 설정을 나눠서 부른다.</li>
 * </ul>
 */
public class PasswordPolicyViolationException extends RuntimeException {

    /** 사용자에게 구분해서 알려줄 규칙. 운영 정책은 {@code length(10) and notUsername}(apply-password-policy.sh). */
    public enum Rule {
        MIN_LENGTH,
        NOT_USERNAME,
        NOT_EMAIL,
        /** 정책에 다른 규칙이 추가됐거나, Keycloak 이 규칙을 알려주지 않은 경우. */
        OTHER
    }

    private static final Map<String, Rule> RULES_BY_KEYCLOAK_CODE = Map.of(
            "invalidPasswordMinLengthMessage", Rule.MIN_LENGTH,
            "invalidPasswordNotUsernameMessage", Rule.NOT_USERNAME,
            "invalidPasswordNotEmailMessage", Rule.NOT_EMAIL);

    private static final Pattern FIRST_NUMBER = Pattern.compile("(\\d+)");

    private final Rule rule;
    private final Integer minLength;

    public PasswordPolicyViolationException(Rule rule, Integer minLength) {
        super("password policy violation: " + rule);
        this.rule = rule;
        this.minLength = minLength;
    }

    public Rule getRule() {
        return rule;
    }

    /** MIN_LENGTH 일 때 Keycloak 이 알려준 최소 길이. 그 외에는 null. */
    public Integer getMinLength() {
        return minLength;
    }

    /**
     * Keycloak 400 응답이 비밀번호 정책 위반이면 예외로 바꿔 돌려주고, 아니면 null(호출부가 원래 예외를 다시 던진다).
     */
    @SuppressWarnings("unchecked")
    public static PasswordPolicyViolationException from(HttpClientErrorException e) {
        if (e.getStatusCode().value() != 400) {
            return null;
        }
        Map<String, Object> body;
        try {
            body = e.getResponseBodyAs(Map.class);
        } catch (RuntimeException parseFailure) {
            return null;
        }
        if (body == null) {
            return null;
        }
        Object error = body.get("error");
        if (error instanceof String code && code.startsWith("invalidPassword")) {
            Rule rule = RULES_BY_KEYCLOAK_CODE.getOrDefault(code, Rule.OTHER);
            Integer minLength = rule == Rule.MIN_LENGTH ? firstNumber(body.get("error_description")) : null;
            return new PasswordPolicyViolationException(rule, minLength);
        }
        if ("Password policy not met".equals(body.get("errorMessage"))) {
            return new PasswordPolicyViolationException(Rule.OTHER, null);
        }
        return null;
    }

    private static Integer firstNumber(Object description) {
        if (!(description instanceof String text)) {
            return null;
        }
        Matcher m = FIRST_NUMBER.matcher(text);
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }
}
