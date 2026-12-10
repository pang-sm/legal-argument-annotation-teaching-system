package com.nju.lawarg.adjudication.domain;

import java.time.Instant;
import java.util.UUID;

public record AdjudicationDecision(
        UUID id,
        UUID taskId,
        UUID segVersionId,
        String targetKind,
        String targetKey,
        UUID sourceSnapshotId,
        String sourceItemId,
        String decidedValue,
        String action,
        String reason,
        UUID decidedBy,
        UUID previousDecisionId,
        Instant createdAt,
        UUID comparisonRoundId) {

    public boolean revoke() {
        return "REVOKE".equals(action);
    }

    public boolean effectiveKind() {
        return switch (action) {
            case "ADOPT", "RELABEL", "CONFIRM_GRAPH", "EXCLUDE", "KEEP_CURRENT" -> true;
            default -> false;
        };
    }
}
