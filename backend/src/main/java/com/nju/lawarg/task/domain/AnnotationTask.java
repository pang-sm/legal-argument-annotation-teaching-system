package com.nju.lawarg.task.domain;

import java.time.Instant;
import java.util.UUID;

public record AnnotationTask(
        UUID id,
        String name,
        UUID scopeId,
        UUID guideVersionId,
        String kind,
        UUID createdBy,
        UUID activeSegId,
        UUID currentFinalId,
        UUID demoPreparedId,
        Long demoPreparedRevision,
        UUID publishedDemoId,
        String demoState,
        long revision,
        Instant createdAt,
        Instant updatedAt) {

    public boolean formal() {
        return "FORMAL".equals(kind);
    }

    public boolean demo() {
        return "DEMO".equals(kind);
    }

    public boolean hasUnifiedSegmentation() {
        return activeSegId != null;
    }
}
