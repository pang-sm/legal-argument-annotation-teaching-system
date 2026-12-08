package com.nju.lawarg.identity.domain;

import java.time.Instant;
import java.util.UUID;

public record UserAccount(
        UUID id,
        String loginName,
        String displayName,
        String passwordHash,
        String status,
        long authRevision,
        Instant createdAt,
        Instant updatedAt) {

    public boolean active() {
        return "ACTIVE".equals(status);
    }

    public boolean disabled() {
        return "DISABLED".equals(status);
    }
}
