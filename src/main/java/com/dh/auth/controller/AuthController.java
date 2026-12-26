package com.dh.auth.controller;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import com.dh.auth.config.CustomerJwtVerifier;
import com.dh.auth.config.CustomerPrincipal;
import com.dh.auth.config.Messages;
import com.dh.auth.dto.AuthDtos.ErrorResponse;
import com.dh.auth.dto.AuthDtos.FindIdRequest;
import com.dh.auth.dto.AuthDtos.FindIdResponse;
import com.dh.auth.dto.AuthDtos.ForgotPasswordRequest;
import com.dh.auth.dto.AuthDtos.LoginRequest;
import com.dh.auth.dto.AuthDtos.MeResponse;
import com.dh.auth.dto.AuthDtos.ResendVerificationRequest;
import com.dh.auth.dto.AuthDtos.ResetPasswordRequest;
import com.dh.auth.dto.AuthDtos.SignupRequest;
import com.dh.auth.dto.AuthDtos.UpdateMarketingRequest;
import com.dh.auth.dto.AuthDtos.UpdateMeRequest;
import com.dh.auth.dto.AuthDtos.VerifyEmailRequest;
import com.dh.auth.entity.Member;
import com.dh.auth.entity.SignupPurpose;
import com.dh.auth.security.KeycloakClient;
import com.dh.auth.service.EmailOtpService;
import com.dh.auth.service.EmailVerificationService;
import com.dh.auth.service.MemberService;
import com.dh.auth.service.MemberWithdrawalService;
import com.dh.auth.service.PhoneVerificationService;
import com.dh.auth.support.PhoneNumbers;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

@Validated
@RestController
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);
    private static final String ACCESS_TOKEN_COOKIE = "ACCESS_TOKEN";
    private static final String REFRESH_TOKEN_COOKIE = "REFRESH_TOKEN";
    private static final String REFRESH_TOKEN_PATH = "/api/auth";
    /** 로그인한 브라우저라는 표시. 토큰이 아니며 화면(posselect-shell)이 읽는다(gateway#445). */
    private static final String LOGIN_SESSION_COOKIE = "LOGIN_SESSION";
    /** 액세스 토큰이 아직 유효하다는 표시. 사라지면 화면이 다음 요청 전에 갱신한다. */
    private static final String LOGIN_FRESH_COOKIE = "LOGIN_FRESH";
    /** 액세스 토큰 만료보다 이만큼 먼저 LOGIN_FRESH 를 없애 만료 직전 요청이 실패하지 않게 한다. */
    private static final long FRESH_MARGIN_SECONDS = 60;
    /** 「로그인 상태 유지」를 켰을 때의 유지 기간. 갱신할 때마다 다시 14일이 된다. */
    private static final long REMEMBER_ME_SECONDS = Duration.ofDays(14).toSeconds();
    /** Max-Age 를 생략해 브라우저를 닫으면 사라지는 쿠키로 만든다. */
    private static final long BROWSER_SESSION = -1;

    private final String cookieDomain;
    private final String frontendBaseUrl;
    private final KeycloakClient keycloakClient;
    private final EmailVerificationService emailVerificationService;
    private final EmailOtpService emailOtpService;
    private final PhoneVerificationService phoneVerificationService;
    private final MemberService memberService;
    private final MemberWithdrawalService memberWithdrawalService;
    private final CustomerJwtVerifier customerJwtVerifier;
    private final Messages messages;

    public AuthController(
            KeycloakClient keycloakClient,
            EmailVerificationService emailVerificationService,
            EmailOtpService emailOtpService,
            PhoneVerificationService phoneVerificationService,
            MemberService memberService,
            MemberWithdrawalService memberWithdrawalService,
            CustomerJwtVerifier customerJwtVerifier,
            Messages messages,
            @Value("${app.cookie-domain}") String cookieDomain,
            @Value("${app.frontend-base-url:}") String frontendBaseUrl) {
        this.keycloakClient = keycloakClient;
        this.emailVerificationService = emailVerificationService;
        this.emailOtpService = emailOtpService;
        this.phoneVerificationService = phoneVerificationService;
        this.memberService = memberService;
        this.memberWithdrawalService = memberWithdrawalService;
        this.customerJwtVerifier = customerJwtVerifier;
        this.messages = messages;
        this.cookieDomain = cookieDomain;
        this.frontendBaseUrl = frontendBaseUrl;
    }

    @PostMapping("/api/auth/signup")
    public ResponseEntity<?> signup(@Valid @RequestBody SignupRequest request) {
        if (!emailOtpService.isVerified(
                request.email(), SignupPurpose.CUSTOMER_SIGNUP, request.emailVerificationToken())) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(new ErrorResponse("EMAIL_NOT_VERIFIED"));
        }
        if (phoneVerificationService.isVerificationRequired()
                && !phoneVerificationService.isRecentlyVerified(request.phoneNumber())) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(new ErrorResponse("PHONE_NOT_VERIFIED"));
        }
        if (memberService.existsByPhoneNumber(request.phoneNumber())) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(new ErrorResponse(messages.get("onboarding.phoneInUse")));
        }

        boolean alreadyExists = keycloakClient.createUser(request.email(), request.name(), request.password());
        if (alreadyExists) {
            KeycloakClient.UserInfo existingUser = keycloakClient.findUser(request.email());
            if (!memberService.existsByKeycloakUserId(existingUser.id())) {
                log.warn("로컬 DB에 연동되지 않은 Keycloak 좀비 유저를 삭제하고 재가입을 시도합니다. sub={}", existingUser.id());
                keycloakClient.deleteUser(request.email());
                keycloakClient.createUser(request.email(), request.name(), request.password());
            } else {
                return ResponseEntity.status(HttpStatus.CONFLICT).build();
            }
        }

        KeycloakClient.UserInfo createdUser = keycloakClient.findUser(request.email());
        try {
            memberService.createMemberForSignup(
                    createdUser.id(), request.phoneNumber(), Boolean.TRUE.equals(request.marketingOptIn()));
        } catch (Exception e) {
            if (MemberService.isPhoneNumberTaken(e)) {
                // 같은 번호의 가입이 동시에 들어와 위 중복 확인을 둘 다 통과한 경우 — DB 유니크가 한쪽을 막는다.
                keycloakClient.deleteUser(request.email());
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(new ErrorResponse(messages.get("onboarding.phoneInUse")));
            }
            log.error("로컬 도메인 가입 처리 중 오류 발생. Keycloak 유저를 롤백(삭제)합니다. sub={}", createdUser.id(), e);
            keycloakClient.deleteUser(request.email());
            throw e;
        }

        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    /** 인증 메일의 링크가 호출하는 엔드포인트. 성공 시 200, 토큰이 없거나 만료/불일치면 400. */
    @PostMapping("/api/auth/verify-email")
    public ResponseEntity<Void> verifyEmail(@Valid @RequestBody VerifyEmailRequest request) {
        boolean verified = keycloakClient.verifyEmail(request.email(), request.token());
        if (!verified) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }
        return ResponseEntity.ok().build();
    }

    /**
     * 인증 메일 재발송. 존재하지 않는 이메일이어도 200을 반환한다(이메일 존재 여부를 응답으로
     * 유추할 수 없게 하기 위함 — 이미 가입된 이메일이라는 정보만 노출되는 signup의 409와는
     * 성격이 다른 엔드포인트라 여기서는 굳이 구분해서 알려주지 않는다).
     */
    @PostMapping("/api/auth/resend-verification")
    public ResponseEntity<Void> resendVerification(@Valid @RequestBody ResendVerificationRequest request) {
        try {
            KeycloakClient.VerificationToken verification = keycloakClient.issueVerificationToken(request.email());
            emailVerificationService.sendVerificationEmail(request.email(), null, verification.token());
        } catch (RuntimeException e) {
            // 사용자를 못 찾는 경우 등 — 존재 여부를 노출하지 않기 위해 조용히 무시
        }
        return ResponseEntity.ok().build();
    }

    @GetMapping("/api/auth/callback")
    public ResponseEntity<?> callback(
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "state", required = false) String state,
            @RequestParam(value = "error", required = false) String error,
            @CookieValue(value = "oauth_state", required = false) String stateCookie,
            HttpServletRequest request) {

        if (error != null && !error.isBlank()) {
            String reason = "access_denied".equalsIgnoreCase(error.trim()) ? "access_denied" : "oauth_error";
            log.warn("소셜 로그인 콜백 OAuth 에러 반환 - reason={}", reason);
            return redirectToAuthError(reason);
        }

        if (code == null || code.isBlank()
                || state == null || state.isBlank()
                || stateCookie == null || !stateCookie.equals(state)) {
            log.warn("소셜 로그인 콜백 state 불일치 또는 code 누락 — CSRF 의심 또는 만료된 요청");
            return redirectToAuthError("invalid_state");
        }

        String redirectUri = resolveCallbackRedirectUri(request);

        KeycloakClient.TokenResponse token;
        try {
            token = keycloakClient.authorizationCodeGrant(code, redirectUri);
        } catch (HttpClientErrorException e) {
            log.error("Failed to get token from Keycloak. redirectUri={}, status={}, response={}",
                    redirectUri, e.getStatusCode(), e.getResponseBodyAsString(), e);
            return redirectToAuthError("token_exchange_failed");
        } catch (RestClientException e) {
            log.error("Failed to call Keycloak token endpoint. redirectUri={}", redirectUri, e);
            return redirectToAuthError("token_exchange_failed");
        }

        // 액세스 토큰으로 사용자 정보 조회 후 로컬 Member 엔티티가 없으면 생성 (최초 로그인)
        String landingPath = "/mypage";
        try {
            KeycloakClient.UserInfo user = keycloakClient.userInfo(token.accessToken());
            if (!memberService.existsByKeycloakUserId(user.id())) {
                memberService.createMemberForSocialLogin(user.id());
                log.info("소셜 로그인 신규 가입 - 고객번호={}", user.id());
            }
            log.info("소셜 로그인 성공 - 고객번호={}", user.id());
            // 약관 동의·휴대폰 인증을 아직 안 한 회원(최초 로그인 포함)은 온보딩으로 보낸다(auth.api#42).
            if (memberService.isOnboardingRequired(user.id()).orElse(false)) {
                landingPath = "/onboarding";
            }
        } catch (Exception e) {
            log.error("소셜 로그인 사용자 동기화 실패", e);
            return redirectToAuthError("sync_failed");
        }

        return ResponseEntity.status(HttpStatus.FOUND)
                .header("Location", landingPath)
                .headers(headers -> addLoginCookies(headers, token))
                .header("Set-Cookie", clearedOAuthStateCookie().toString())
                .build();
    }

    private ResponseEntity<Void> redirectToAuthError(String reason) {
        String base = stripTrailingSlash(frontendBaseUrl);
        String location = base.isEmpty()
                ? "/auth/error?reason=" + reason
                : base + "/auth/error?reason=" + reason;
        return ResponseEntity.status(HttpStatus.FOUND)
                .header("Location", location)
                .header("Set-Cookie", clearedOAuthStateCookie().toString())
                .build();
    }

    private ResponseCookie clearedOAuthStateCookie() {
        return ResponseCookie.from("oauth_state", "")
                .path("/")
                .maxAge(0)
                .sameSite("Lax")
                .secure(true)
                .build();
    }

    /**
     * Keycloak 토큰 교환에 사용할 redirect_uri 를 결정한다 (auth.api#90).
     *
     * <p>운영 환경에서는 {@code app.frontend-base-url}({@code FRONTEND_BASE_URL})을 단일 기준(canonical)으로
     * 사용해 프록시 헤더 누락으로 내부 포트(8080)가 섞이는 문제를 원천 차단한다.
     * 로컬 개발 등 {@code frontend-base-url}이 비어 있는 경우에만 {@code X-Forwarded-*} 헤더로 폴백한다.
     */
    private String resolveCallbackRedirectUri(HttpServletRequest request) {
        String base = stripTrailingSlash(frontendBaseUrl);
        if (!base.isEmpty()) {
            return base + "/api/auth/callback";
        }

        String forwardedProto = firstHeaderToken(request.getHeader("X-Forwarded-Proto"));
        String forwardedHost = firstHeaderToken(request.getHeader("X-Forwarded-Host"));
        String forwardedPort = firstHeaderToken(request.getHeader("X-Forwarded-Port"));

        String scheme = forwardedProto != null ? forwardedProto : request.getScheme();
        String host;
        if (forwardedHost != null) {
            host = stripDefaultPort(forwardedHost);
            if (!host.contains(":") && forwardedPort != null
                    && !forwardedPort.equals("80") && !forwardedPort.equals("443")) {
                host = host + ":" + forwardedPort;
            }
        } else {
            host = request.getServerName();
            int port = request.getServerPort();
            if (port != 80 && port != 443) {
                host = host + ":" + port;
            }
        }
        return scheme + "://" + host + "/api/auth/callback";
    }

    private static String stripTrailingSlash(String url) {
        if (url == null) {
            return "";
        }
        String trimmed = url.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String firstHeaderToken(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        int comma = header.indexOf(',');
        String token = (comma >= 0 ? header.substring(0, comma) : header).trim();
        return token.isEmpty() ? null : token;
    }

    private static String stripDefaultPort(String host) {
        if (host.endsWith(":80")) {
            return host.substring(0, host.length() - 3);
        }
        if (host.endsWith(":443")) {
            return host.substring(0, host.length() - 4);
        }
        return host;
    }

    @PostMapping("/api/auth/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request) {
        KeycloakClient.TokenResponse token;
        try {
            token = keycloakClient.passwordGrant(
                    request.email(), request.password(), Boolean.TRUE.equals(request.rememberMe()));
        } catch (HttpClientErrorException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        KeycloakClient.UserInfo user = keycloakClient.findUser(request.email());
        if (!user.emailVerified()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(new ErrorResponse("EMAIL_NOT_VERIFIED"));
        }

        log.info("로그인 성공 - 고객번호={}", user.id());

        return ResponseEntity.ok().headers(headers -> addLoginCookies(headers, token)).build();
    }

    /**
     * 액세스 토큰이 만료됐거나 곧 만료될 때 화면이 다음 요청 전에 호출한다(gateway#445).
     * REFRESH_TOKEN 쿠키가 없거나 만료/폐기된 경우 401을 반환하고 로그인 쿠키를 모두 지운다.
     * 여러 탭이 같은 토큰으로 동시에 불러도 된다 — 렐름이 쓴 리프레시 토큰을 폐기하지 않는다(revokeRefreshToken=false).
     */
    @PostMapping("/api/auth/refresh")
    public ResponseEntity<Void> refresh(
            @CookieValue(value = REFRESH_TOKEN_COOKIE, required = false) String refreshToken) {
        if (refreshToken == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).headers(this::clearLoginCookies).build();
        }

        KeycloakClient.TokenResponse token;
        try {
            token = keycloakClient.refreshToken(refreshToken);
        } catch (HttpClientErrorException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .headers(this::clearLoginCookies)
                    .build();
        }

        return ResponseEntity.ok().headers(headers -> addLoginCookies(headers, token)).build();
    }

    /**
     * 이름 + 휴대폰 번호(또는 가입일)로 이메일을 찾는다(gateway#463).
     *
     * <p>{@code phoneNumber} 가 있으면 E.164 로 정규화해 로컬 회원({@code members.current_phone_number})과
     * Keycloak 계정을 조회하고 이름이 정확히 일치하면 마스킹된 이메일을 200 으로 반환한다.
     * 없으면 404(가입일 방식과 동일한 빈 본문으로 계정 존재 여부를 노출하지 않는다).
     * 둘 다 비어 있거나 휴대폰 번호 형식이 유효하지 않으면 400 을 반환한다.
     */
    @PostMapping("/api/auth/find-id")
    public ResponseEntity<?> findId(@Valid @RequestBody FindIdRequest request) {
        String phoneNumber = request.phoneNumber() == null ? "" : request.phoneNumber().trim();
        String joinDate = request.joinDate() == null ? "" : request.joinDate().trim();

        if (phoneNumber.isEmpty() && joinDate.isEmpty()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(new ErrorResponse(messages.get("validation.findId.target.required")));
        }

        if (!phoneNumber.isEmpty()) {
            String e164 = PhoneNumbers.toE164(phoneNumber).orElse(null);
            if (e164 == null) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                        .body(new ErrorResponse(messages.get("validation.phone.invalid")));
            }
            String expectedName = request.name().trim();
            return memberService.findByPhoneNumber(e164)
                    .flatMap(member -> keycloakClient.findUserById(member.getKeycloakUserId()))
                    .filter(user -> user.name() != null
                            && user.name().trim().equals(expectedName)
                            && user.email() != null
                            && !user.email().isBlank())
                    .map(user -> ResponseEntity.ok(new FindIdResponse(maskEmail(user.email()))))
                    .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).build());
        }

        return keycloakClient.findEmailByNameAndJoinDate(request.name(), joinDate)
                .map(email -> ResponseEntity.ok(new FindIdResponse(maskEmail(email))))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).build());
    }

    /**
     * 비밀번호 재설정 메일 발송. 존재하지 않는 이메일이어도 200을 반환한다(resend-verification과
     * 동일하게 이메일 존재 여부를 노출하지 않기 위함).
     */
    @PostMapping("/api/auth/forgot-password")
    public ResponseEntity<Void> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        try {
            KeycloakClient.UserInfo user = keycloakClient.findUser(request.email());
            KeycloakClient.VerificationToken reset = keycloakClient.issuePasswordResetToken(request.email());
            emailVerificationService.sendPasswordResetEmail(request.email(), user.name(), reset.token());
        } catch (RuntimeException e) {
            // 사용자를 못 찾는 경우 등 — 존재 여부를 노출하지 않기 위해 조용히 무시
        }
        return ResponseEntity.ok().build();
    }

    /** 비밀번호 재설정 메일의 링크가 호출하는 엔드포인트. 성공 시 200, 토큰이 없거나 만료/불일치면 400. */
    @PostMapping("/api/auth/reset-password")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        boolean reset = keycloakClient.resetPassword(request.email(), request.token(), request.newPassword());
        if (!reset) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }
        return ResponseEntity.ok().build();
    }

    @PostMapping("/api/auth/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(value = REFRESH_TOKEN_COOKIE, required = false) String refreshToken) {
        if (refreshToken != null) {
            try {
                keycloakClient.logout(refreshToken);
            } catch (RestClientException e) {
                // 이미 끝난 세션이거나 Keycloak 장애 — 이 브라우저의 쿠키는 그래도 지운다.
                log.warn("Keycloak 세션 종료 실패 - {}", e.getClass().getSimpleName());
            }
        }
        return ResponseEntity.ok()
                .headers(this::clearLoginCookies)
                .build();
    }

    /**
     * 회원 탈퇴 — 로컬 개인정보를 파기하고 Keycloak 계정을 삭제한다.
     *
     * <p>예전에는 {@code withdrawn_at} 만 세팅하는 soft withdraw 였는데, 그러면
     * {@code member_addresses} 의 수령인명·연락처·주소가 그대로 남아 개인정보 파기가 되지 않았다
     * (auth.api#40). 지금은 관리자 삭제와 <b>같은</b> {@link MemberWithdrawalService} 를 쓴다.
     *
     * <p>주문 이력(order.api)은 전자상거래법상 보존 대상이라 지우지 않는다.
     */
    @DeleteMapping("/api/auth/me")
    public ResponseEntity<?> deleteMe(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        // 실패하면 쿠키와 Keycloak 계정을 그대로 두어 고객이 다시 탈퇴할 수 있게 한다(gateway#446).
        try {
            memberWithdrawalService.withdraw(principal.userId());
        } catch (RuntimeException e) {
            log.error("회원 탈퇴 처리 실패: sub={}", principal.userId(), e);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new ErrorResponse("WITHDRAWAL_FAILED"));
        }

        return ResponseEntity.ok()
                .headers(this::clearLoginCookies)
                .build();
    }

    private void addLoginCookies(HttpHeaders headers, KeycloakClient.TokenResponse token) {
        long sessionMaxAge = token.offline() ? REMEMBER_ME_SECONDS : BROWSER_SESSION;
        long freshMaxAge = Math.max(0, token.expiresInSeconds() - FRESH_MARGIN_SECONDS);
        addCookie(headers, ACCESS_TOKEN_COOKIE, token.accessToken(), "/", true, token.expiresInSeconds());
        addCookie(headers, REFRESH_TOKEN_COOKIE, token.refreshToken(), REFRESH_TOKEN_PATH, true, sessionMaxAge);
        addCookie(headers, LOGIN_SESSION_COOKIE, "1", "/", false, sessionMaxAge);
        addCookie(headers, LOGIN_FRESH_COOKIE, "1", "/", false, freshMaxAge);
    }

    private void clearLoginCookies(HttpHeaders headers) {
        addCookie(headers, ACCESS_TOKEN_COOKIE, "", "/", true, 0);
        addCookie(headers, REFRESH_TOKEN_COOKIE, "", REFRESH_TOKEN_PATH, true, 0);
        addCookie(headers, LOGIN_SESSION_COOKIE, "", "/", false, 0);
        addCookie(headers, LOGIN_FRESH_COOKIE, "", "/", false, 0);
    }

    private void addCookie(HttpHeaders headers, String name, String value, String path, boolean httpOnly, long maxAge) {
        headers.add(HttpHeaders.SET_COOKIE, ResponseCookie.from(name, value)
                .domain(cookieDomain)
                .httpOnly(httpOnly)
                .secure(true)
                .path(path)
                .maxAge(maxAge)
                .sameSite("Lax")
                .build()
                .toString());
    }

    /** user@example.com -> u***@example.com */
    private String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return email;
        }
        return email.charAt(0) + "***" + email.substring(at);
    }

    /**
     * Keycloak customer realm JWT 서명·만료·issuer 를 백엔드에서 직접 재검증해 사용자 정보를 돌려준다
     * (auth.api#82). 게이트웨이 주입 헤더만 실은 위조 호출은 401 로 거부된다.
     *
     * <p>로컬 {@code members} 행이 있으면 {@code phoneNumber}·{@code marketingOptIn} 을 함께 채우고,
     * 없으면 {@code null} 로 두어 하위 호환을 유지한다.
     *
     * @author lee-dohyun
     * @since 2026-12-25
     * @see <a href="https://github.com/lee-dohyun/auth.api/issues/117">auth.api#117</a>
     */
    @GetMapping("/api/auth/me")
    public ResponseEntity<MeResponse> me(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Member member = memberService.findByKeycloakUserId(principal.userId()).orElse(null);
        return ResponseEntity.ok(new MeResponse(
                principal.email(),
                principal.name(),
                member != null ? member.getCurrentPhoneNumber() : null,
                member != null ? Boolean.valueOf(member.isMarketingOptIn()) : null));
    }

    /**
     * 내 정보(이메일·이름·비밀번호)를 수정한다. 입력값 형식·길이를 {@code @Valid} 로 검증하고,
     * Keycloak 중복 이메일 충돌(409)은 HTTP 409 와 로케일별 안내 문구로 변환한다.
     *
     * @author lee-dohyun
     * @since 2026-12-25
     * @see <a href="https://github.com/lee-dohyun/auth.api/issues/117">auth.api#117</a>
     */
    @PutMapping("/api/auth/me")
    public ResponseEntity<?> updateMe(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @Valid @RequestBody UpdateMeRequest request) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MeResponse updated;
        try {
            updated = keycloakClient.updateUserById(
                    principal.userId(),
                    principal.email(),
                    principal.name(),
                    request.email(),
                    request.name(),
                    request.password());
        } catch (ResponseStatusException e) {
            if (e.getStatusCode() == HttpStatus.CONFLICT) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(new ErrorResponse(messages.get("profile.emailInUse")));
            }
            throw e;
        }
        Member member = memberService.findByKeycloakUserId(principal.userId()).orElse(null);
        return ResponseEntity.ok(new MeResponse(
                updated.email(),
                updated.name(),
                member != null ? member.getCurrentPhoneNumber() : updated.phoneNumber(),
                member != null ? Boolean.valueOf(member.isMarketingOptIn()) : updated.marketingOptIn()));
    }

    /**
     * 마케팅 정보 수신 동의 여부를 변경한다.
     *
     * <p>로그인 후 전용 경로이므로 게이트웨이 {@code PUBLIC_EXACT_PATHS} 등록 대상이 아니다.
     * 위조 {@code X-User-Id} 헤더 단독 호출을 막기 위해 다른 {@code /api/auth/me} 경로와 동일하게
     * {@link CustomerJwtVerifier} 로 JWT 서명을 재검증한다.
     *
     * @author lee-dohyun
     * @since 2026-12-25
     * @see <a href="https://github.com/lee-dohyun/auth.api/issues/117">auth.api#117</a>
     */
    @PutMapping("/api/auth/me/marketing")
    public ResponseEntity<MeResponse> updateMarketing(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @Valid @RequestBody UpdateMarketingRequest request) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return memberService.updateMarketingOptIn(principal.userId(), request.marketingOptIn())
                .map(member -> ResponseEntity.ok(new MeResponse(
                        principal.email(),
                        principal.name(),
                        member.getCurrentPhoneNumber(),
                        member.isMarketingOptIn())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
