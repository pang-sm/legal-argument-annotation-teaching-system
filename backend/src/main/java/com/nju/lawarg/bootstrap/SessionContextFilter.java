package com.nju.lawarg.bootstrap;

import com.nju.lawarg.identity.application.CsrfTokens;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.application.CurrentSession;
import com.nju.lawarg.identity.application.CurrentUserHolder;
import com.nju.lawarg.identity.application.IdentityService;
import com.nju.lawarg.common.ErrorCodes;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 建立请求级上下文：requestId、可信会话身份与 CSRF 校验。
 * 页面角色选择、请求体中的 ownerId 都不能作为身份来源。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class SessionContextFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(SessionContextFilter.class);

    public static final String SESSION_COOKIE = "LAWARG_SESSION";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final Set<String> CSRF_EXEMPT = Set.of(
            "/api/v1/auth/login", "/api/v1/auth/register", "/api/v1/health");

    private final IdentityService identity;
    private final String csrfSecret;
    private final boolean secureCookies;

    public SessionContextFilter(IdentityService identity,
                                @Value("${lawarg.security.csrf-secret:dev-only-change-me}") String csrfSecret,
                                @Value("${lawarg.security.secure-cookies:false}") boolean secureCookies) {
        this.identity = identity;
        this.csrfSecret = csrfSecret;
        this.secureCookies = secureCookies;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String requestId = UUID.randomUUID().toString();
        request.setAttribute("requestId", requestId);
        response.setHeader("X-Request-Id", requestId);

        String token = readCookie(request, SESSION_COOKIE);
        Optional<IdentityService.SessionResolution> resolved = identity.resolveSession(token);
        UUID sessionId = null;
        if (resolved.isPresent()) {
            CurrentUser user = resolved.get().user();
            CurrentUserHolder.set(user);
            sessionId = resolved.get().sessionId();
            CurrentSession.set(sessionId);
        }

        try {
            if (requiresCsrf(request, sessionId)) {
                String provided = request.getHeader("X-XSRF-TOKEN");
                if (!CsrfTokens.matches(provided, sessionId, csrfSecret)) {
                    log.info("CSRF 校验失败 requestId={} path={}", requestId, request.getRequestURI());
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    response.setContentType("application/json;charset=UTF-8");
                    response.getWriter().write("{\"code\":\"" + ErrorCodes.CSRF_FAILED + "\",\"message\":\"缺少或无效的 CSRF 令牌\","
                            + "\"requestId\":\"" + requestId + "\",\"details\":[]}");
                    return;
                }
            }
            chain.doFilter(request, response);
        } finally {
            CurrentUserHolder.clear();
            CurrentSession.clear();
        }
    }

    private boolean requiresCsrf(HttpServletRequest request, UUID sessionId) {
        if (SAFE_METHODS.contains(request.getMethod())) {
            return false;
        }
        String path = request.getRequestURI();
        if (!path.startsWith("/api/v1") || CSRF_EXEMPT.contains(path)) {
            return false;
        }
        return sessionId != null;
    }

    public static String readCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (name.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }

    public boolean secureCookies() {
        return secureCookies;
    }

    public String csrfSecret() {
        return csrfSecret;
    }
}
