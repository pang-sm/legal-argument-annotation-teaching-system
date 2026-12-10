package com.nju.lawarg.identity.application;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.identity.domain.RoleCode;
import com.nju.lawarg.identity.domain.UserAccount;
import com.nju.lawarg.identity.infrastructure.AccountRepository;
import com.nju.lawarg.identity.infrastructure.RoleApplicationRepository;
import com.nju.lawarg.identity.infrastructure.RoleGrantRepository;
import com.nju.lawarg.identity.infrastructure.SessionRepository;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class AccountAdministrationService {

    public record UserView(UUID id, String loginName, String displayName, String status,
                           Set<String> roles, Instant createdAt) {
    }

    private final AccountRepository accounts;
    private final RoleGrantRepository grants;
    private final RoleApplicationRepository applications;
    private final SessionRepository sessions;
    private final RoleQueryService roleQuery;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AccountAdministrationService(AccountRepository accounts,
                                        RoleGrantRepository grants,
                                        RoleApplicationRepository applications,
                                        SessionRepository sessions,
                                        RoleQueryService roleQuery) {
        this.accounts = accounts;
        this.grants = grants;
        this.applications = applications;
        this.sessions = sessions;
        this.roleQuery = roleQuery;
    }

    public List<UserView> list() {
        var rolesById = grants.activeRolesAll();
        List<UserView> views = new ArrayList<>();
        for (UserAccount a : accounts.findAll()) {
            views.add(new UserView(a.id(), a.loginName(), a.displayName(), a.status(),
                    rolesById.getOrDefault(a.id(), Set.of()), a.createdAt()));
        }
        return views;
    }

    @Transactional
    public UserAccount create(UUID adminId, String loginName, String displayName,
                              String password, Set<String> roles) {
        String name = loginName == null ? "" : loginName.trim().toLowerCase();
        if (name.length() < 3 || name.length() > 64) {
            throw ApiException.invalid(ErrorCodes.INVALID_LOGIN_NAME, "账号长度需为 3～64 个字符");
        }
        if (displayName == null || displayName.isBlank()) {
            throw ApiException.invalid(ErrorCodes.INVALID_DISPLAY_NAME, "显示名称不能为空");
        }
        IdentityService.validatePassword(password);
        if (accounts.loginNameExists(name)) {
            throw ApiException.conflict(ErrorCodes.LOGIN_NAME_TAKEN, "该账号已存在");
        }
        UserAccount account = new UserAccount(UUID.randomUUID(), name, displayName.trim(),
                encoder.encode(password), "ACTIVE", 0, Instant.now(), Instant.now());
        accounts.insert(account);
        for (String role : normalizeRoles(roles)) {
            grants.grant(account.id(), role, adminId);
        }
        return account;
    }

    @Transactional
    public void setStatus(UUID adminId, UUID targetId, String status) {
        UserAccount target = accounts.findById(targetId)
                .orElseThrow(() -> ApiException.notFound("账号不存在"));
        if (!"ACTIVE".equals(status) && !"DISABLED".equals(status)) {
            throw ApiException.invalid(ErrorCodes.INVALID_STATUS, "状态只能为 ACTIVE 或 DISABLED");
        }
        if ("DISABLED".equals(status) && target.active() && isLastActiveAdmin(targetId)) {
            throw ApiException.conflict(ErrorCodes.LAST_ADMIN, "不能停用最后一个有效的系统管理员");
        }
        accounts.updateStatus(targetId, status);
        if ("DISABLED".equals(status)) {
            sessions.revokeAllForUser(targetId);
        }
    }

    @Transactional
    public void resetPassword(UUID adminId, UUID targetId, String newPassword) {
        accounts.findById(targetId).orElseThrow(() -> ApiException.notFound("账号不存在"));
        IdentityService.validatePassword(newPassword);
        accounts.updatePassword(targetId, encoder.encode(newPassword));
        // 重置凭据立即撤销原会话，旧会话不能继续使用。
        sessions.revokeAllForUser(targetId);
    }

    /** 授予或撤销角色。撤销不删除任何历史业务数据，仅使后续授权失效。 */
    @Transactional
    public void changeRoles(UUID adminId, UUID targetId, Set<String> toGrant, Set<String> toRevoke) {
        accounts.findById(targetId).orElseThrow(() -> ApiException.notFound("账号不存在"));
        Set<String> current = grants.activeRoles(targetId);

        for (String raw : toGrant) {
            String role = requireRole(raw);
            if (!current.contains(role)) {
                grants.grant(targetId, role, adminId);
            }
        }
        for (String raw : toRevoke) {
            String role = requireRole(raw);
            if (RoleCode.ADMIN.name().equals(role) && current.contains(role) && isLastActiveAdmin(targetId)) {
                throw ApiException.conflict(ErrorCodes.LAST_ADMIN, "不能撤销最后一个有效系统管理员的角色");
            }
            if (current.contains(role)) {
                grants.revoke(targetId, role);
            }
        }
        Set<String> after = grants.activeRoles(targetId);
        if (!current.equals(after)) {
            accounts.bumpAuthRevision(targetId);
        }
    }

    private boolean isLastActiveAdmin(UUID candidateId) {
        long activeAdmins = accounts.findAll().stream()
                .filter(UserAccount::active)
                .filter(a -> grants.activeRoles(a.id()).contains(RoleCode.ADMIN.name()))
                .count();
        boolean candidateIsAdmin = grants.activeRoles(candidateId).contains(RoleCode.ADMIN.name());
        return candidateIsAdmin && activeAdmins <= 1;
    }

    private static Set<String> normalizeRoles(Set<String> roles) {
        Set<String> result = new LinkedHashSet<>();
        if (roles != null) {
            for (String r : roles) {
                result.add(requireRole(r));
            }
        }
        return result;
    }

    private static String requireRole(String raw) {
        return RoleCode.parse(raw)
                .orElseThrow(() -> ApiException.invalid(ErrorCodes.UNKNOWN_ROLE, "未知角色: " + raw))
                .name();
    }
}
