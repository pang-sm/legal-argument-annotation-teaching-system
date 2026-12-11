package com.nju.lawarg.annotation.api;

import com.nju.lawarg.annotation.infrastructure.MetricRepository;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
public class MetricPeriodController {
    private final AuthorizationPolicy auth;
    private final MetricRepository metrics;

    public MetricPeriodController(AuthorizationPolicy auth, MetricRepository metrics) {
        this.auth = auth;
        this.metrics = metrics;
    }

    public record Summary(long sampleCount, long scoredCount, BigDecimal meanValue) {}
    public record Period(LocalDate start, LocalDate end, Summary approved, Summary candidate) {}

    @GetMapping("/api/v1/admin/metric-periods")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Period> compare(@RequestParam UUID definitionId,
                                @RequestParam LocalDate startA, @RequestParam LocalDate endA,
                                @RequestParam LocalDate startB, @RequestParam LocalDate endB) {
        auth.requireAdmin();
        metrics.findDefinition(definitionId).orElseThrow(() -> ApiException.notFound("指标口径不存在"));
        return List.of(period(definitionId, startA, endA), period(definitionId, startB, endB));
    }

    private Period period(UUID definitionId, LocalDate start, LocalDate end) {
        if (start.isAfter(end) || start.getYear() < 1 || end.getYear() > 9999) {
            throw ApiException.invalid("INVALID_METRIC_PERIOD", "请提供有效的周期起止日期");
        }
        var groups = metrics.periodGroups(definitionId, start, end);
        return new Period(start, end, summary(groups, true), summary(groups, false));
    }

    private static Summary summary(List<MetricRepository.PeriodGroup> groups, boolean approved) {
        return groups.stream().filter(group -> group.approved() == approved).findFirst()
                .map(group -> new Summary(group.sampleCount(), group.scoredCount(), group.meanValue()))
                .orElseGet(() -> new Summary(0, 0, null));
    }
}
