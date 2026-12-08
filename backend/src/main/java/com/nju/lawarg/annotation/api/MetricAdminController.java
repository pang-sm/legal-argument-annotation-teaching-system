package com.nju.lawarg.annotation.api;

import com.nju.lawarg.annotation.domain.MetricDefinition;
import com.nju.lawarg.annotation.infrastructure.MetricRepository;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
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

    public MetricAdminController(AuthorizationPolicy auth, MetricRepository metrics) {
        this.auth = auth;
        this.metrics = metrics;
    }

    @GetMapping
    public List<MetricDefinition> list() {
        auth.requireAdmin();
        return metrics.listDefinitions();
    }

    @PostMapping("/{id}/confirm")
    public MetricDefinition confirm(@PathVariable UUID id) {
        CurrentUser admin = auth.requireAdmin();
        MetricDefinition definition = metrics.findDefinition(id)
                .orElseThrow(() -> ApiException.notFound("指标口径不存在"));
        if (!definition.confirmed()) {
            metrics.confirmDefinition(id, admin.userId());
        }
        return metrics.findDefinition(id).orElseThrow(() -> ApiException.notFound("指标口径不存在"));
    }
}
