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
        Instant createdAt) {

    public boolean revoke() {
        return "REVOKE".equals(action);
    }

    public boolean effectiveKind() {
        return "ADOPT".equals(action) || "RELABEL".equals(action) || "CONFIRM_GRAPH".equals(action);
    }
}
