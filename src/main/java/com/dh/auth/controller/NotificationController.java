package com.dh.auth.controller;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.config.CustomerJwtVerifier;
import com.dh.auth.config.CustomerPrincipal;
import com.dh.auth.dto.NotificationDtos.InboxResponse;
import com.dh.auth.dto.NotificationDtos.NotificationResponse;
import com.dh.auth.dto.NotificationDtos.UnreadCountResponse;
import com.dh.auth.service.NotificationService;

/**
 * 내 알림함 — 공통 헤더(posselect-shell)의 알림 버튼 및 마이페이지 알림함이 부른다
 * (gateway#180, posselect-shell#79, auth.api#82, gateway#463).
 *
 * <p>회원은 JWT 서명 재검증으로 확보한 Keycloak {@code sub} 로만 식별한다. 위조 헤더 단독 호출은 401.
 */
@RestController
public class NotificationController {

    private static final String ACCESS_TOKEN_COOKIE = "ACCESS_TOKEN";

    private final NotificationService notificationService;
    private final CustomerJwtVerifier customerJwtVerifier;

    public NotificationController(
            NotificationService notificationService,
            CustomerJwtVerifier customerJwtVerifier) {
        this.notificationService = notificationService;
        this.customerJwtVerifier = customerJwtVerifier;
    }

    @GetMapping("/api/auth/notifications")
    public ResponseEntity<InboxResponse> inbox(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "false") boolean unreadOnly,
            @RequestParam(required = false) String type) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return notificationService.inbox(principal.userId(), page, size, unreadOnly, type)
                .map(inbox -> ResponseEntity.ok()
                        .header("X-Total-Count", String.valueOf(inbox.totalElements()))
                        .body(new InboxResponse(
                                inbox.unreadCount(),
                                inbox.items().stream().map(NotificationResponse::from).toList(),
                                inbox.totalElements(),
                                inbox.page(),
                                inbox.size(),
                                inbox.totalPages())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** 배지 숫자만. 헤더가 주기적으로 부르므로 목록을 싣지 않는다. */
    @GetMapping("/api/auth/notifications/unread-count")
    public ResponseEntity<UnreadCountResponse> unreadCount(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return notificationService.unreadCount(principal.userId())
                .map(count -> ResponseEntity.ok(new UnreadCountResponse(count)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** 한 건 읽음. 내 알림이 아니면 403 이 아니라 404 — 그 id 의 존재를 드러내지 않는다. */
    @PostMapping("/api/auth/notifications/{id}/read")
    public ResponseEntity<Void> markRead(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @PathVariable UUID id) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return notificationService.markRead(principal.userId(), id)
                ? ResponseEntity.noContent().build()
                : ResponseEntity.notFound().build();
    }

    @PostMapping("/api/auth/notifications/read-all")
    public ResponseEntity<Void> markAllRead(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        notificationService.markAllRead(principal.userId());
        return ResponseEntity.noContent().build();
    }

    /** 알림 단건 삭제. 내 알림이 아니면 403 이 아니라 404. */
    @DeleteMapping("/api/auth/notifications/{id}")
    public ResponseEntity<Void> delete(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @PathVariable UUID id) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return notificationService.delete(principal.userId(), id)
                ? ResponseEntity.noContent().build()
                : ResponseEntity.notFound().build();
    }

    /** 읽은 알림만 일괄 삭제한다. 안 읽은 알림은 보존된다. */
    @DeleteMapping("/api/auth/notifications/read")
    public ResponseEntity<Void> deleteRead(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        notificationService.deleteRead(principal.userId());
        return ResponseEntity.noContent().build();
    }
}
