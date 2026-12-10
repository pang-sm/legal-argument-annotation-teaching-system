package com.nju.lawarg.adjudication.domain;

import java.time.Instant;
import java.util.UUID;

public record ReviewIssue(
        UUID id,
        UUID taskId,
        String objectRef,
        String question,
        String state,
        String opinion,
        String confirmedPerson,
        String evidence,
        UUID recordedBy,
        Instant resolvedAt,
        Instant createdAt,
        long revision,
        UUID segVersionId,
        boolean historical) {

    public boolean pending() {
        return "PENDING".equals(state);
    }
}
