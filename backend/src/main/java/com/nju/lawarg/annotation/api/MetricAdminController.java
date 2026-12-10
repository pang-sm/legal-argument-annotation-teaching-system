package com.nju.lawarg.annotation.api;

import com.nju.lawarg.annotation.domain.MetricDefinition;
import com.nju.lawarg.annotation.infrastructure.MetricRepository;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.AuditLog;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 一致性口径的登记与确认。只有经确认的口径才能用于正式统一确认；
 * 系统不猜测公式，也不以演示百分比绕过。
 */
@RestController
@RequestMapping("/api/v1/admin/metric-definitions")
public class MetricAdminController {

    private final AuthorizationPolicy auth;
    private final MetricRepository metrics;

    private final AuditLog audit;

    public record Approval(String approvalEvidence, String approvedBy, LocalDate approvedOn) {}

    public MetricAdminController(AuthorizationPolicy auth, MetricRepository metrics, AuditLog audit) {
        this.auth = auth;
        this.metrics = metrics;
        this.audit = audit;
    }

    @GetMapping
    public List<MetricDefinition> list() {
        auth.requireAdmin();
        return metrics.listDefinitions();
    }

    @PostMapping("/{id}/confirm")
    @Transactional
    public MetricDefinition confirm(@PathVariable UUID id, @RequestBody(required = false) Approval approval) {
        CurrentUser admin = auth.requireAdmin();
        MetricDefinition definition = metrics.findDefinition(id)
                .orElseThrow(() -> ApiException.notFound("指标口径不存在"));
        if (approval == null || approval.approvalEvidence() == null || approval.approvalEvidence().isBlank()
                || approval.approvedBy() == null || approval.approvedBy().isBlank() || approval.approvedOn() == null) {
            throw ApiException.unprocessable("MISSING_METRIC_APPROVAL", "须登记领域批准人、批准日期与书面依据");
        }
        if (!definition.supportsBoundaryAgreement() || "RETIRED".equals(definition.state())) {
            throw ApiException.conflict("METRIC_NOT_READY", "该指标版本未提供可正式启用的切割计算口径");
        }
        String evidence = approval.approvalEvidence().strip();
        String approver = approval.approvedBy().strip();
        boolean registered = metrics.confirmDefinition(id, admin.userId(), evidence, approver, approval.approvedOn());
        MetricDefinition result = metrics.findDefinition(id).orElseThrow();
        if (!evidence.equals(result.approvalEvidence()) || !approver.equals(result.approvedBy())
                || !approval.approvedOn().equals(result.approvedOn())) {
            throw ApiException.conflict("METRIC_APPROVAL_FROZEN", "该版口径的书面批准已冻结，请登记新版本");
        }
        if (registered) {
            audit.record(admin.userId(), "METRIC_APPROVAL_RECORDED", "METRIC_DEFINITION", id, null,
                    Map.of("versionCode", result.versionCode(), "approvedOn", result.approvedOn().toString()));
        }
        return result;
    }
}
