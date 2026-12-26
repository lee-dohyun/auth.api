package com.dh.auth.config;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * {@code /api/admin/**} 은 admin.front(Keycloak staff realm 로그인)만 호출할 수 있어야 하므로
 * admin.front 가 전달하는 Authorization Bearer 토큰을 여기서 다시 검증한다.
 *
 * <p>admin.front 의 미들웨어는 admin.posselect.com 을 거칠 때만 도는 방어선이다. 백엔드가 역할을
 * 보지 않으면 다른 역할의 staff 계정이 API 를 직접 호출해 그 제한을 우회할 수 있다(product.api#25).
 *
 * <p><b>product.api 의 같은 이름 클래스와 다른 점</b>: 저쪽은 GET 을 공개로 두지만
 * 여기서는 <b>GET 도 막는다.</b> 회원 목록은 그 자체가 개인정보라 조회에도 인가가 필요하다.
 */
@Component
public class AdminAuthInterceptor implements HandlerInterceptor {

    private static final Logger logger = LoggerFactory.getLogger(AdminAuthInterceptor.class);

    /** 인증된 {@link AdminPrincipal} 을 담아두는 요청 속성 키 — 컨트롤러가 "누가 했는가"를 로그에 남길 때 쓴다. */
    public static final String PRINCIPAL_ATTRIBUTE = "adminPrincipal";

    /**
     * 경로 접두사 -> 필요 역할(하나라도 있으면 통과). admin.front {@code lib/menu.ts} 의
     * apiPrefixes/requiredRoles 와 값이 같아야 한다. 새 경로를 추가하면 여기와
     * {@code WebConfig.addPathPatterns} 둘 다 등록할 것.
     */
    private static final Map<String, String[]> PATH_ROLES = Map.of(
            "/api/admin/members", new String[] { "MEMBER_MANAGER", "SYSTEM_ADMIN" },
            // 등급 정책 관리(gateway#80). 회원 등급 수동 조정은 /api/admin/members/{sub}/grade 라 위 규칙을 탄다.
            "/api/admin/member-grades", new String[] { "MEMBER_MANAGER", "SYSTEM_ADMIN" },
            // 1:1 고객 문의 관리(gateway#335).
            "/api/admin/inquiries", new String[] { "MEMBER_MANAGER", "SYSTEM_ADMIN" },
            // 입점·광고 문의 관리(gateway#412). PARTNER 는 staff realm 의 입점 담당 직원 역할이다.
            "/api/admin/business-inquiries", new String[] { "PARTNER", "SYSTEM_ADMIN" },
            // 화면으로 가입한 판매자의 계정 열기(gateway#433). product.api 의 판매자 심사와 같은 역할이 맡는다.
            "/api/admin/partner-signups", new String[] { "PARTNER", "SYSTEM_ADMIN" },
            // 직원 가입 심사와 역할 지정(gateway#434). 권한을 주는 일이라 SYSTEM_ADMIN 만 한다.
            "/api/admin/staff-signups", new String[] { "SYSTEM_ADMIN" },
            // 공지사항·FAQ 관리(gateway#417). 고객 안내라 1:1 문의와 같은 역할이 맡는다.
            "/api/admin/notices", new String[] { "MEMBER_MANAGER", "SYSTEM_ADMIN" },
            "/api/admin/faqs", new String[] { "MEMBER_MANAGER", "SYSTEM_ADMIN" },
            // 감사 기록 조회(gateway#416). 기록 대상인 담당자 역할에는 열지 않는다.
            "/api/admin/audit-logs", new String[] { "SYSTEM_ADMIN" });

    private final AdminJwtVerifier verifier;

    public AdminAuthInterceptor(AdminJwtVerifier verifier) {
        this.verifier = verifier;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        String[] requiredRoles = resolveRequiredRoles(request.getRequestURI());
        String authHeader = request.getHeader("Authorization");
        String token = authHeader != null && authHeader.startsWith("Bearer ")
                ? authHeader.substring("Bearer ".length())
                : null;
        AdminPrincipal admin = verifier.verify(token);
        if (admin == null) {
            response.sendError(HttpStatus.FORBIDDEN.value(), "admin only");
            return false;
        }
        if (requiredRoles == null) {
            response.sendError(HttpStatus.FORBIDDEN.value(), "admin only");
            return false;
        }
        if (!admin.hasAnyRole(requiredRoles)) {
            logger.warn("admin 요청 거부(역할 부족): {} {} by sub={} roles={}",
                    request.getMethod(), request.getRequestURI(), admin.subject(), admin.roles());
            response.sendError(HttpStatus.FORBIDDEN.value(), "admin only");
            return false;
        }
        request.setAttribute(PRINCIPAL_ATTRIBUTE, admin);
        return true;
    }

    /** 가장 구체적으로(긴 접두사로) 매칭되는 역할 목록을 고른다. */
    private String[] resolveRequiredRoles(String uri) {
        return PATH_ROLES.entrySet().stream()
                .filter(e -> uri.equals(e.getKey()) || uri.startsWith(e.getKey() + "/"))
                .max((a, b) -> Integer.compare(a.getKey().length(), b.getKey().length()))
                .map(Map.Entry::getValue)
                // 인터셉터가 등록된 경로인데 PATH_ROLES 에 없으면 설정 누락이다 —
                // SYSTEM_ADMIN 우회까지 막는 fail-closed 를 위해 null 을 반환해 즉시 거부한다(gateway#443).
                .orElse(null);
    }
}
