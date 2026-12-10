package com.nju.lawarg.identity.application;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.identity.domain.RoleApplication;
import com.nju.lawarg.identity.domain.RoleCode;
import com.nju.lawarg.identity.infrastructure.RoleApplicationRepository;
import com.nju.lawarg.identity.infrastructure.RoleGrantRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class RoleAdministrationService {

    private final RoleApplicationRepository applications;
    private final RoleGrantRepository grants;

    public RoleAdministrationService(RoleApplicationRepository applications, RoleGrantRepository grants) {
        this.applications = applications;
        this.grants = grants;
    }

    /** 普通用户只能自助申请学生或标注员；管理性角色只能由管理员授予。 */
    @Transactional
    public RoleApplication apply(UUID userId, String requestedRole, String reason) {
        RoleCode role = RoleCode.parse(requestedRole)
                .orElseThrow(() -> ApiException.invalid(ErrorCodes.UNKNOWN_ROLE, "未知角色"));
        if (!role.selfApplicable()) {
            throw ApiException.forbidden("只能申请学生或标注员角色；其他角色由管理员授予");
        }
        if (grants.activeRoles(userId).contains(role.name())) {
            throw ApiException.conflict(ErrorCodes.ROLE_ALREADY_HELD, "已拥有该角色");
        }
        if (applications.pendingExists(userId, role.name())) {
            throw ApiException.conflict(ErrorCodes.APPLICATION_PENDING, "该角色申请正在等待审批");
        }
        RoleApplication app = new RoleApplication(UUID.randomUUID(), userId, role.name(),
                "PENDING", reason == null ? null : reason.trim(), null, null, Instant.now());
        applications.insert(app);
        return app;
    }

    /**
     * 审批决定。重复审批返回已确定的结果，不重复授予角色。
     */
    @Transactional
    public RoleApplication decide(UUID applicationId, String decision, UUID adminId) {
        RoleApplication app = applications.findById(applicationId)
                .orElseThrow(() -> ApiException.notFound("申请不存在"));
        String target = "APPROVE".equalsIgnoreCase(decision) ? "APPROVED"
                : "REJECT".equalsIgnoreCase(decision) ? "REJECTED" : null;
        if (target == null) {
            throw ApiException.invalid(ErrorCodes.INVALID_DECISION, "决定只能为 APPROVE 或 REJECT");
        }
        if (!"PENDING".equals(app.state())) {
            // 幂等：已决定则原样返回，不再改变授权
            return app;
        }
        int updated = applications.decide(applicationId, target, adminId);
        if (updated == 0) {
            return applications.findById(applicationId).orElseThrow(() -> ApiException.notFound("申请不存在"));
        }
        if ("APPROVED".equals(target) && !grants.activeRoles(app.userId()).contains(app.requestedRole())) {
            grants.grant(app.userId(), app.requestedRole(), adminId);
        }
        return applications.findById(applicationId).orElseThrow(() -> ApiException.notFound("申请不存在"));
    }

    public List<RoleApplication> pending() {
        return applications.list("PENDING");
    }

    public List<RoleApplication> mine(UUID userId) {
        return applications.listByUser(userId);
    }
}
