package com.nju.lawarg.annotation.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record MetricRecord(
        UUID id,
        UUID taskId,
        UUID definitionId,
        List<String> inputIds,
        String scopeHash,
        BigDecimal numerator,
        BigDecimal denominator,
        BigDecimal value,
        String evidence,
        UUID recordedBy,
        boolean confirmed,
        Instant createdAt) {
}
