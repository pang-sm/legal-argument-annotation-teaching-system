package com.nju.lawarg.guide.domain;

import java.time.Instant;
import java.util.UUID;

public record GuideVersion(
        UUID id,
        String versionCode,
        UUID sourceFileId,
        String sourceHash,
        String state,
        UUID confirmedBy,
        Instant effectiveAt,
        Instant createdAt,
        long revision) {

    public GuideVersion(UUID id, String versionCode, UUID sourceFileId, String sourceHash, String state,
                        UUID confirmedBy, Instant effectiveAt, Instant createdAt) {
        this(id, versionCode, sourceFileId, sourceHash, state, confirmedBy, effectiveAt, createdAt, 0);
    }

    public boolean active() {
        return "ACTIVE".equals(state);
    }
}
