package com.dh.auth.config;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.dh.auth.security.PasswordPolicyViolationException;

/**
 * Keycloak 비밀번호 정책 위반을 400 으로 응답한다(gateway#327). 가입·비밀번호 재설정·내 정보 수정 공통.
 *
 * <p>응답 모양: {@code {"error":"<요청 로케일 문구>","code":"PASSWORD_POLICY_VIOLATION","rule":"MIN_LENGTH","minLength":10}}.
 * {@code error} 는 다른 400 과 같은 자리라 프론트의 {@code readErrorMessage} 가 그대로 보여 주고,
 * {@code code}/{@code rule} 은 화면이 "링크 만료" 같은 다른 400 과 구분할 때 쓴다.
 *
 * <p>렐름 정책이 꺼져 있으면 Keycloak 이 이 400 을 내지 않으므로 이 핸들러는 타지 않는다.
 */
@RestControllerAdvice
public class PasswordPolicyExceptionHandler {

    public static final String CODE = "PASSWORD_POLICY_VIOLATION";

    public record PasswordPolicyErrorResponse(String error, String code, String rule, Integer minLength) {
    }

    private final Messages messages;

    public PasswordPolicyExceptionHandler(Messages messages) {
        this.messages = messages;
    }

    @ExceptionHandler(PasswordPolicyViolationException.class)
    public ResponseEntity<PasswordPolicyErrorResponse> handle(PasswordPolicyViolationException e) {
        String message = switch (e.getRule()) {
            case MIN_LENGTH -> e.getMinLength() != null
                    ? messages.get("password.policy.minLength", e.getMinLength())
                    : messages.get("password.policy.other");
            case NOT_USERNAME -> messages.get("password.policy.notUsername");
            case NOT_EMAIL -> messages.get("password.policy.notEmail");
            case OTHER -> messages.get("password.policy.other");
        };
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new PasswordPolicyErrorResponse(message, CODE, e.getRule().name(), e.getMinLength()));
    }
}
