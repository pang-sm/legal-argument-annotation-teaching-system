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
        Instant createdAt) {

    public boolean active() {
        return "ACTIVE".equals(state);
    }
}
