package com.nju.lawarg.identity.api;

import com.nju.lawarg.bootstrap.SessionContextFilter;
import com.nju.lawarg.identity.application.CsrfTokens;
import com.nju.lawarg.identity.application.CurrentSession;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.application.CurrentUserHolder;
import com.nju.lawarg.identity.application.IdentityService;
import com.nju.lawarg.identity.domain.UserAccount;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    public record RegisterRequest(@NotBlank String loginName, @NotBlank String displayName,
                                  @NotBlank String password) {
    }

    public record LoginRequest(@NotBlank String loginName, @NotBlank String password) {
    }

    public record MeResponse(String userId, String loginName, String displayName,
                             List<String> roles, String csrfToken) {
    }

    private final IdentityService identity;
    private final String csrfSecret;
    private final boolean secureCookies;
    private final Duration sessionTtl;

    public AuthController(IdentityService identity,
                          @Value("${lawarg.security.csrf-secret:dev-only-change-me}") String csrfSecret,
                          @Value("${lawarg.security.secure-cookies:false}") boolean secureCookies,
                          @Value("${lawarg.session.ttl:PT8H}") Duration sessionTtl) {
        this.identity = identity;
        this.csrfSecret = csrfSecret;
        this.secureCookies = secureCookies;
        this.sessionTtl = sessionTtl;
    }

    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> register(@Valid @RequestBody RegisterRequest request) {
        UserAccount account = identity.register(request.loginName(), request.displayName(), request.password());
        return ResponseEntity.status(201).body(Map.of(
                "userId", account.id().toString(),
                "loginName", account.loginName(),
                "displayName", account.displayName(),
                "roles", List.of()));
    }

    @PostMapping("/login")
    public ResponseEntity<MeResponse> login(@Valid @RequestBody LoginRequest request) {
        IdentityService.LoginResult result = identity.login(request.loginName(), request.password());
        IdentityService.SessionResolution session = identity.resolveSession(result.token())
                .orElseThrow(() -> new IllegalStateException("会话建立失败"));
        CurrentUser user = session.user();
        String csrf = CsrfTokens.forSession(session.sessionId(), csrfSecret);
        MeResponse body = new MeResponse(user.userId().toString(), user.loginName(),
                user.displayName(), user.roles().stream().sorted().toList(), csrf);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, sessionCookie(result.token()).toString())
                .body(body);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        identity.logout(SessionContextFilter.readCookie(request, SessionContextFilter.SESSION_COOKIE));
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, expireCookie().toString())
                .build();
    }

    @GetMapping("/me")
    public MeResponse me() {
        CurrentUser user = CurrentUserHolder.require();
        String csrf = CurrentSession.get()
                .map(id -> CsrfTokens.forSession(id, csrfSecret))
                .orElse("");
        return new MeResponse(user.userId().toString(), user.loginName(), user.displayName(),
                user.roles().stream().sorted().toList(), csrf);
    }

    private ResponseCookie sessionCookie(String token) {
        return ResponseCookie.from(SessionContextFilter.SESSION_COOKIE, token)
                .httpOnly(true).secure(secureCookies).sameSite("Strict").path("/")
                .maxAge(sessionTtl).build();
    }

    private ResponseCookie expireCookie() {
        return ResponseCookie.from(SessionContextFilter.SESSION_COOKIE, "")
                .httpOnly(true).secure(secureCookies).sameSite("Strict").path("/")
                .maxAge(Duration.ZERO).build();
    }
}
