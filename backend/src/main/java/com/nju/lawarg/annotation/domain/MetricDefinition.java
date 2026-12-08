package com.nju.lawarg.annotation.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 可版本化的一致性指标口径。未经确认的口径只能保存提案与比对内容，
 * 不能用于正式统一确认。
 */
public record MetricDefinition(
        UUID id,
        String stage,
        String unit,
        String formula,
        String missingPolicy,
        String versionCode,
        String state,
        UUID confirmedBy,
        Instant confirmedAt,
        Instant createdAt) {

    public boolean confirmed() {
        return "CONFIRMED".equals(state);
    }
}
