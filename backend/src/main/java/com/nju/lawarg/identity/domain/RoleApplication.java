package com.nju.lawarg.identity.domain;

import java.time.Instant;
import java.util.UUID;

public record RoleApplication(
        UUID id,
        UUID userId,
        String requestedRole,
        String state,
        String reason,
        UUID decidedBy,
        Instant decidedAt,
        Instant createdAt,
        long revision) {
}
