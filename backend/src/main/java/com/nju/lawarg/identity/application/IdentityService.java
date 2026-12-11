package com.nju.lawarg.identity.application;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.identity.domain.UserAccount;
import com.nju.lawarg.identity.infrastructure.AccountRepository;
import com.nju.lawarg.identity.infrastructure.RoleGrantRepository;
import com.nju.lawarg.identity.infrastructure.SessionRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class IdentityService {

    public record LoginResult(String token, UserAccount account, Set<String> roles) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final AccountRepository accounts;
    private final RoleGrantRepository grants;
    private final SessionRepository sessions;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final Duration sessionTtl;
    private final OperationReceipts receipts;
    private final CredentialReceiptHash credentialHash;

    public IdentityService(AccountRepository accounts,
                           RoleGrantRepository grants,
                           SessionRepository sessions, OperationReceipts receipts,
                           CredentialReceiptHash credentialHash,
                           @Value("${lawarg.session.ttl:PT8H}") Duration sessionTtl) {
        this.accounts = accounts;
        this.grants = grants;
        this.sessions = sessions;
        this.sessionTtl = sessionTtl;
        this.receipts = receipts;
        this.credentialHash = credentialHash;
    }

    public record RegistrationResult(UUID userId, String loginName, String displayName, List<String> roles) {
    }

    record NewAccount(String loginName, String displayName, String password) {
        static NewAccount of(String loginName, String displayName, String password) {
            String name = normalizeLoginName(loginName);
            if (name.length() < 3 || name.length() > 64 || name.indexOf(0) >= 0) {
                throw ApiException.invalid(ErrorCodes.INVALID_LOGIN_NAME, "账号长度需为 3～64 个字符");
            }
            String display = displayName == null ? "" : displayName.trim();
            if (display.isBlank() || display.length() > 100 || display.indexOf(0) >= 0) {
                throw ApiException.invalid(ErrorCodes.INVALID_DISPLAY_NAME, "显示名称不能为空且不超过 100 字");
            }
            validatePassword(password);
            return new NewAccount(name, display, password);
        }

        UserAccount encodedBy(BCryptPasswordEncoder encoder) {
            Instant now = Instant.now();
            return new UserAccount(UUID.randomUUID(), loginName, displayName, encoder.encode(password),
                    "ACTIVE", 0, now, now);
        }
    }

    /** 注册只创建普通账号，不默认授予任何业务角色。 */
    @Transactional
    public RegistrationResult register(String loginName, String displayName, String password, UUID operationId) {
        NewAccount input = NewAccount.of(loginName, displayName, password);
        String hash = credentialHash.forRequest(operationId, "register", input);
        receipts.lock("anonymous-register:" + operationId);
        return accounts.registrationReplay(operationId, hash, RegistrationResult.class).orElseGet(() -> {
            UserAccount account = input.encodedBy(encoder);
            if (!accounts.insertIfAvailable(account)) {
                throw ApiException.conflict(ErrorCodes.LOGIN_NAME_TAKEN, "该账号已存在");
            }
            RegistrationResult result = new RegistrationResult(account.id(), account.loginName(),
                    account.displayName(), List.of());
            accounts.saveRegistration(operationId, hash, account.id(), result);
            return result;
        });
    }

    @Transactional
    public LoginResult login(String loginName, String password) {
        UserAccount account = accounts.lockLoginForShare(normalizeLoginName(loginName))
                .orElseThrow(() -> ApiException.unauthorized("账号或口令不正确"));
        if (!encoder.matches(password == null ? "" : password, account.passwordHash())) {
            throw ApiException.unauthorized("账号或口令不正确");
        }
        if (!account.active()) {
            throw ApiException.unauthorized("账号已停用");
        }
        String token = newToken();
        sessions.insert(UUID.randomUUID(), Hashes.sha256(token), account.id(),
                Instant.now().plus(sessionTtl));
        return new LoginResult(token, account, grants.activeRoles(account.id()));
    }

    @Transactional
    public void logout(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        sessions.findByTokenHash(Hashes.sha256(token)).ifPresent(s -> sessions.revoke(s.id()));
    }

    public record SessionResolution(UUID sessionId, CurrentUser user) {
    }

    public java.util.Optional<SessionResolution> resolveSession(String token) {
        if (token == null || token.isBlank()) {
            return java.util.Optional.empty();
        }
        return sessions.findByTokenHash(Hashes.sha256(token))
                .filter(s -> s.revokedAt() == null && s.expiresAt().isAfter(Instant.now()))
                .flatMap(s -> accounts.findById(s.userId())
                        .filter(UserAccount::active)
                        .map(a -> new SessionResolution(s.id(), new CurrentUser(a.id(), a.loginName(),
                                a.displayName(), new LinkedHashSet<>(grants.activeRoles(a.id()))))));
    }

    public java.util.Optional<CurrentUser> resolve(String token) {
        return resolveSession(token).map(SessionResolution::user);
    }

    public CurrentUser loadCurrent(UUID userId) {
        UserAccount account = accounts.findById(userId)
                .orElseThrow(() -> ApiException.unauthorized("账号不存在"));
        return new CurrentUser(account.id(), account.loginName(), account.displayName(),
                new LinkedHashSet<>(grants.activeRoles(account.id())));
    }

    public static void validatePassword(String password) {
        if (password == null || password.length() < 8) {
            throw ApiException.invalid(ErrorCodes.WEAK_PASSWORD, "口令至少 8 位");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw ApiException.invalid(ErrorCodes.WEAK_PASSWORD, "口令最长为 72 个 UTF-8 字节");
        }
    }

    private static String normalizeLoginName(String loginName) {
        return loginName == null ? "" : loginName.trim().toLowerCase(Locale.ROOT);
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
