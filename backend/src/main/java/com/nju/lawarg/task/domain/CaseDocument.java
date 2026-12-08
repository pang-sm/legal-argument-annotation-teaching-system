package com.nju.lawarg.task.domain;

import java.time.Instant;
import java.util.UUID;

public record CaseDocument(
        UUID id,
        String documentType,
        String title,
        String sourceUri,
        boolean answerPublic,
        UUID createdBy,
        Instant createdAt) {

    public boolean ordinary() {
        return "ORDINARY".equals(documentType);
    }
}
