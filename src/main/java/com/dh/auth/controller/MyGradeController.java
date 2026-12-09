package com.dh.auth.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.config.CustomerJwtVerifier;
import com.dh.auth.config.CustomerPrincipal;
import com.dh.auth.service.MyGradeService;
import com.dh.auth.service.MyGradeService.MyGrade;

/**
 * 마이페이지 등급 카드용 조회 (gateway#81, auth.api#82).
 *
 * <p>회원은 JWT 재검증으로 확보한 Keycloak {@code sub} 로만 식별한다 — 경로·쿼리나 위조 헤더로
 * 남의 등급을 조회할 수 없다.
 */
@RestController
public class MyGradeController {

    private static final String ACCESS_TOKEN_COOKIE = "ACCESS_TOKEN";

    private final MyGradeService myGradeService;
    private final CustomerJwtVerifier customerJwtVerifier;

    public MyGradeController(MyGradeService myGradeService, CustomerJwtVerifier customerJwtVerifier) {
        this.myGradeService = myGradeService;
        this.customerJwtVerifier = customerJwtVerifier;
    }

    @GetMapping("/api/auth/me/grade")
    public ResponseEntity<MyGrade> myGrade(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return myGradeService.find(principal.userId())
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
