package com.nju.lawarg.annotation.domain;

import java.time.Instant;
import java.util.UUID;

public record SegmentationVersion(
        UUID id,
        UUID taskId,
        String kind,
        UUID ownerId,
        String state,
        UUID scopeId,
        UUID parentId,
        UUID confirmedBy,
        String contentHash,
        long revision,
        Instant createdAt,
        UUID confirmationMetricId) {

    public boolean proposal() {
        return "PROPOSAL".equals(kind);
    }

    public boolean unified() {
        return "UNIFIED".equals(kind);
    }
}
