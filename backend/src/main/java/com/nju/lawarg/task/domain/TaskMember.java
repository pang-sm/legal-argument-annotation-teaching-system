package com.nju.lawarg.task.domain;

import java.time.Instant;
import java.util.UUID;

public record TaskMember(
        UUID id,
        UUID taskId,
        UUID userId,
        String memberKind,
        Instant assignedAt,
        Instant endedAt) {

    public boolean active() {
        return endedAt == null;
    }
}
