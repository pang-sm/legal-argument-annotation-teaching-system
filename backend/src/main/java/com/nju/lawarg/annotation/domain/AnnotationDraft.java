package com.nju.lawarg.annotation.domain;

import java.time.Instant;
import java.util.UUID;

public record AnnotationDraft(
        UUID id,
        UUID taskId,
        UUID ownerId,
        UUID segVersionId,
        UUID guideVersionId,
        String payload,
        String contentHash,
        long revision,
        Instant updatedAt) {
}
