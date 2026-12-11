package com.nju.lawarg.identity.application;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.ErrorCodes;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.identity.domain.RoleApplication;
import com.nju.lawarg.identity.domain.RoleCode;
import com.nju.lawarg.identity.domain.UserAccount;
import com.nju.lawarg.identity.infrastructure.AccountRepository;
import com.nju.lawarg.identity.infrastructure.RoleApplicationRepository;
import com.nju.lawarg.identity.infrastructure.RoleGrantRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class RoleAdministrationService {
    public record AccountSummary(String name, Set<String> roles) {
    }

    public AccountSummary applicant(UUID id) {
        String displayName = accounts.findById(id).map(UserAccount::displayName).orElse(id.toString());
        return new AccountSummary(displayName, grants.activeRoles(id));
    }

    private final RoleApplicationRepository applications;
    private final RoleGrantRepository grants;
    private final AccountRepository accounts;
    private final AccountAdministrationService accountAdministration;
    private final OperationReceipts receipts;

    public RoleAdministrationService(RoleApplicationRepository applications, RoleGrantRepository grants,
                                     AccountRepository accounts, AccountAdministrationService accountAdministration,
                                     OperationReceipts receipts) {
        this.applications = applications;
        this.grants = grants;
        this.accounts = accounts;
        this.accountAdministration = accountAdministration;
        this.receipts = receipts;
    }

    @Transactional
    public RoleApplication apply(UUID userId, String requestedRole, String reason, UUID operationId) {
        accounts.lockById(userId).filter(UserAccount::active)
                .orElseThrow(() -> ApiException.unauthorized("账号已停用"));
        RoleCode role = RoleCode.parse(requestedRole)
                .orElseThrow(() -> ApiException.invalid(ErrorCodes.UNKNOWN_ROLE, "未知角色"));
        String note = reason == null ? "" : reason.trim();
        if (note.indexOf(0) >= 0) {
            throw ApiException.unprocessable("INVALID_APPLICATION_REASON", "申请理由含无效字符");
        }
        var key = new OperationReceipts.Key(userId, "ROLE_APPLY", OperationReceipts.CREATION_SCOPE, operationId);
        String hash = OperationReceipts.requestHash(List.of(role.name(), note));
        receipts.lock(key);
        return receipts.replay(key, hash, RoleApplication.class).orElseGet(() -> {
            if (!role.selfApplicable()) {
                throw ApiException.forbidden("只能申请学生或标注员角色；其他角色由管理员授予");
            }
            if (grants.activeRoles(userId).contains(role.name())) {
                throw ApiException.conflict(ErrorCodes.ROLE_ALREADY_HELD, "已拥有该角色");
            }
            if (applications.pendingExists(userId, role.name())) {
                throw ApiException.conflict(ErrorCodes.APPLICATION_PENDING, "该角色申请正在等待审批");
            }
            RoleApplication app = applications.insert(UUID.randomUUID(), userId, role.name(),
                    note.isEmpty() ? null : note);
            receipts.save(key, hash, app.id(), "ROLE_APPLICATION", app);
            return app;
        });
    }

    @Transactional
    public RoleApplication decide(UUID applicationId, String decision, UUID adminId,
                                  long revision, UUID operationId) {
        accountAdministration.lockAuthorizedAdmin(adminId);
        String target = "APPROVE".equalsIgnoreCase(decision) ? "APPROVED"
                : "REJECT".equalsIgnoreCase(decision) ? "REJECTED" : null;
        if (target == null) {
            throw ApiException.invalid(ErrorCodes.INVALID_DECISION, "决定只能为 APPROVE 或 REJECT");
        }
        var key = new OperationReceipts.Key(adminId, "ROLE_DECISION", applicationId, operationId);
        String hash = OperationReceipts.requestHash(List.of(revision, target));
        receipts.lock(key);
        return receipts.replay(key, hash, RoleApplication.class).orElseGet(() -> {
            RoleApplication pending = find(applicationId);
            UserAccount account = accounts.lockById(pending.userId())
                    .orElseThrow(() -> ApiException.notFound("申请账号不存在"));
            RoleApplication app = applications.lockById(applicationId)
                    .orElseThrow(() -> ApiException.notFound("申请不存在"));
            AccountAdministrationService.requireRevision(revision, app.revision());
            if (!"PENDING".equals(app.state())) {
                throw ApiException.conflict("APPLICATION_ALREADY_DECIDED", "该申请已审批");
            }
            if ("APPROVED".equals(target)) {
                if (!account.active()) {
                    throw ApiException.conflict("APPLICANT_DISABLED", "不能批准已停用账号的申请");
                }
                if (!grants.activeRoles(app.userId()).contains(app.requestedRole())) {
                    grants.grant(app.userId(), app.requestedRole(), adminId);
                    accounts.bumpAuthRevision(app.userId());
                }
            }
            RoleApplication result = applications.decide(applicationId, target, adminId);
            receipts.save(key, hash, result.id(), "ROLE_APPLICATION", result);
            return result;
        });
    }

    public RoleApplication find(UUID applicationId) {
        return applications.findById(applicationId).orElseThrow(() -> ApiException.notFound("申请不存在"));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<RoleApplication> list(UUID userId, String state, String requestedRole, PageRequest page) {
        String normalizedState = state == null ? null : state.trim().toUpperCase(Locale.ROOT);
        if (normalizedState != null && !Set.of("PENDING", "APPROVED", "REJECTED").contains(normalizedState)) {
            throw ApiException.unprocessable("INVALID_APPLICATION_STATE", "申请状态无效");
        }
        String role = null;
        if (requestedRole != null) {
            role = RoleCode.parse(requestedRole).filter(RoleCode::selfApplicable).map(Enum::name)
                    .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.UNKNOWN_ROLE, "申请角色无效"));
        }
        return applications.list(userId, normalizedState, role, page);
    }

    public List<RoleApplication> mine(UUID userId) {
        return applications.listByUser(userId);
    }
}
