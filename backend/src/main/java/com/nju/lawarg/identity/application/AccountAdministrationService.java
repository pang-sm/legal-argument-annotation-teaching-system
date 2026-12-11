package com.nju.lawarg.identity.application;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.ErrorCodes;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.identity.domain.RoleCode;
import com.nju.lawarg.identity.domain.UserAccount;
import com.nju.lawarg.identity.infrastructure.AccountRepository;
import com.nju.lawarg.identity.infrastructure.RoleGrantRepository;
import com.nju.lawarg.identity.infrastructure.SessionRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

@Service
public class AccountAdministrationService {
    public record UserView(UUID id, String loginName, String displayName, String status,
                           List<String> roles, Instant createdAt, long revision) {
    }

    public record CreatedUser(UUID userId, String loginName, String displayName, String status,
                              List<String> roles, long revision) {
    }

    private final AccountRepository accounts;
    private final RoleGrantRepository grants;
    private final SessionRepository sessions;
    private final OperationReceipts receipts;
    private final CredentialReceiptHash credentialHash;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AccountAdministrationService(AccountRepository accounts, RoleGrantRepository grants,
                                        SessionRepository sessions, OperationReceipts receipts,
                                        CredentialReceiptHash credentialHash) {
        this.accounts = accounts;
        this.grants = grants;
        this.sessions = sessions;
        this.receipts = receipts;
        this.credentialHash = credentialHash;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<UserView> list(String keyword, String role, String status, PageRequest page) {
        return filtered(keyword, role, status, page, true);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<UserView> listAssignable(String keyword, String role, PageRequest page) {
        return filtered(keyword, role, "ACTIVE", page, false);
    }

    private PageView<UserView> filtered(String keyword, String role, String status, PageRequest page,
                                        boolean searchLogin) {
        String query = keyword == null || keyword.isBlank() ? null : keyword.trim().toLowerCase(Locale.ROOT);
        if (query != null && (query.length() > 100 || query.indexOf(0) >= 0)) {
            throw ApiException.unprocessable("INVALID_USER_KEYWORD", "账号关键词无效");
        }
        String roleFilter = role == null ? null : RoleCode.parse(role).map(Enum::name)
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.UNKNOWN_ROLE, "账号角色无效"));
        String statusFilter = status == null ? null : normalizeStatus(status);
        PageView<UserAccount> result = accounts.page(query, roleFilter, statusFilter, page, searchLogin);
        return PageView.of(page, result.items().stream().map(this::view).toList(), result.total());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public UserView detail(UUID id) {
        return view(find(id));
    }

    @Transactional
    public CreatedUser create(UUID adminId, String loginName, String displayName, String password,
                              Set<String> roles, UUID operationId) {
        lockAuthorizedAdmin(adminId);
        var input = IdentityService.NewAccount.of(loginName, displayName, password);
        var normalizedRoles = normalizeRoles(roles);
        var key = new OperationReceipts.Key(adminId, "ACCOUNT_CREATE", OperationReceipts.CREATION_SCOPE, operationId);
        String hash = credentialHash.forRequest(operationId, "admin-create", List.of(input, normalizedRoles));
        receipts.lock(key);
        return receipts.replay(key, hash, CreatedUser.class).orElseGet(() -> {
            UserAccount account = input.encodedBy(encoder);
            if (!accounts.insertIfAvailable(account)) {
                throw ApiException.conflict(ErrorCodes.LOGIN_NAME_TAKEN, "该账号已存在");
            }
            normalizedRoles.forEach(role -> grants.grant(account.id(), role, adminId));
            var result = new CreatedUser(account.id(), account.loginName(), account.displayName(),
                    account.status(), List.copyOf(normalizedRoles), account.authRevision());
            receipts.save(key, hash, account.id(), "USER_ACCOUNT", result);
            return result;
        });
    }

    @Transactional
    public UserView setStatus(UUID adminId, UUID targetId, String status, long revision, UUID operationId) {
        lockAuthorizedAdmin(adminId);
        String normalized = normalizeStatus(status);
        var key = new OperationReceipts.Key(adminId, "ACCOUNT_STATUS", targetId, operationId);
        String hash = OperationReceipts.requestHash(List.of(revision, normalized));
        receipts.lock(key);
        return receipts.replay(key, hash, UserView.class).orElseGet(() -> {
            UserAccount target = lockAccount(targetId, revision);
            if ("DISABLED".equals(normalized) && target.active() && isLastActiveAdmin(target)) {
                throw ApiException.conflict(ErrorCodes.LAST_ADMIN, "不能停用最后一个有效的系统管理员");
            }
            if (!target.status().equals(normalized)) {
                accounts.updateStatus(targetId, normalized);
                if ("DISABLED".equals(normalized)) {
                    sessions.revokeAllForUser(targetId);
                }
            }
            return saveAccountResult(key, hash, targetId);
        });
    }

    @Transactional
    public long resetPassword(UUID adminId, UUID targetId, String newPassword, long revision) {
        lockAuthorizedAdmin(adminId);
        lockAccount(targetId, revision);
        IdentityService.validatePassword(newPassword);
        accounts.updatePassword(targetId, encoder.encode(newPassword));
        sessions.revokeAllForUser(targetId);
        return revision + 1;
    }

    /** 授予或撤销角色。撤销保留所有历史业务数据。 */
    @Transactional
    public UserView changeRoles(UUID adminId, UUID targetId, Set<String> toGrant, Set<String> toRevoke,
                                long revision, UUID operationId) {
        lockAuthorizedAdmin(adminId);
        var grant = normalizeRoles(toGrant);
        var revoke = normalizeRoles(toRevoke);
        if (grant.stream().anyMatch(revoke::contains)) {
            throw ApiException.unprocessable("CONFLICTING_ROLE_CHANGE", "同一角色不能同时授予和撤销");
        }
        var key = new OperationReceipts.Key(adminId, "ACCOUNT_ROLES", targetId, operationId);
        String hash = OperationReceipts.requestHash(List.of(revision, grant, revoke));
        receipts.lock(key);
        return receipts.replay(key, hash, UserView.class).orElseGet(() -> {
            UserAccount target = lockAccount(targetId, revision);
            Set<String> current = grants.activeRoles(targetId);
            if (revoke.contains(RoleCode.ADMIN.name()) && isLastActiveAdmin(target)) {
                throw ApiException.conflict(ErrorCodes.LAST_ADMIN, "不能撤销最后一个有效系统管理员的角色");
            }
            boolean changed = false;
            for (String role : grant) {
                if (!current.contains(role)) {
                    grants.grant(targetId, role, adminId);
                    changed = true;
                }
            }
            for (String role : revoke) {
                changed |= grants.revoke(targetId, role) > 0;
            }
            if (changed) {
                accounts.bumpAuthRevision(targetId);
            }
            return saveAccountResult(key, hash, targetId);
        });
    }

    void lockAuthorizedAdmin(UUID adminId) {
        accounts.lockAdministration();
        if (accounts.findById(adminId).filter(UserAccount::active).isEmpty()
                || !grants.activeRoles(adminId).contains(RoleCode.ADMIN.name())) {
            throw ApiException.forbidden("需要系统管理员角色");
        }
    }

    private UserAccount find(UUID id) {
        return accounts.findById(id).orElseThrow(() -> ApiException.notFound("账号不存在"));
    }

    private UserAccount lockAccount(UUID id, long expectedRevision) {
        UserAccount target = accounts.lockById(id).orElseThrow(() -> ApiException.notFound("账号不存在"));
        requireRevision(expectedRevision, target.authRevision());
        return target;
    }

    static void requireRevision(long expected, long actual) {
        if (expected != actual) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, ErrorCodes.STALE_REVISION,
                    "版本已修改，请刷新后再操作", actual);
        }
    }

    private UserView saveAccountResult(OperationReceipts.Key key, String hash, UUID targetId) {
        UserView result = view(find(targetId));
        receipts.save(key, hash, targetId, "USER_ACCOUNT", result);
        return result;
    }

    private UserView view(UserAccount account) {
        return new UserView(account.id(), account.loginName(), account.displayName(), account.status(),
                List.copyOf(grants.activeRoles(account.id())), account.createdAt(), account.authRevision());
    }

    private boolean isLastActiveAdmin(UserAccount candidate) {
        return candidate.active() && grants.activeRoles(candidate.id()).contains(RoleCode.ADMIN.name())
                && accounts.countActiveAdministrators() <= 1;
    }

    private static String normalizeStatus(String status) {
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ACTIVE", "DISABLED").contains(normalized)) {
            throw ApiException.unprocessable(ErrorCodes.INVALID_STATUS, "状态只能为 ACTIVE 或 DISABLED");
        }
        return normalized;
    }

    private static Set<String> normalizeRoles(Set<String> roles) {
        Set<String> result = new TreeSet<>();
        if (roles != null) {
            for (String role : roles) {
                result.add(RoleCode.parse(role).map(Enum::name)
                        .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.UNKNOWN_ROLE, "未知角色")));
            }
        }
        return result;
    }
}
