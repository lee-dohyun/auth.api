package com.dh.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.sun.net.httpserver.HttpServer;

/**
 * {@link KeycloakClient#updateUserById} 가 Keycloak 409 Conflict(중복 이메일/username)를
 * {@link ResponseStatusException}(HTTP 409)으로 변환함을 검증한다.
 *
 * @author lee-dohyun
 * @since 2026-12-25
 * @see <a href="https://github.com/lee-dohyun/auth.api/issues/117">auth.api#117</a>
 */
class KeycloakClientConflictTest {

    private HttpServer server;
    private KeycloakClient client;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/realms/customer/protocol/openid-connect/token", exchange -> {
            byte[] body = "{\"access_token\":\"svc-token\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/admin/realms/customer/users/sub-1", exchange -> {
            byte[] body = "{\"errorMessage\":\"User exists with same email\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(409, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        String baseUrl = "http://localhost:" + server.getAddress().getPort();
        client = new KeycloakClient(baseUrl, "customer", "auth-api-backend", "secret");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    @DisplayName("Keycloak 사용자 수정이 409 Conflict 를 반환하면 ResponseStatusException(409) 으로 변환된다")
    void 중복_이메일_409_변환() {
        assertThatThrownBy(() -> client.updateUserById(
                "sub-1", "old@posselect.com", "홍길동", "dup@posselect.com", null, null))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> {
                    ResponseStatusException rse = (ResponseStatusException) ex;
                    assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(rse.getReason()).isEqualTo("이미 사용 중인 이메일입니다.");
                });
    }
}
