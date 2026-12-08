package com.nju.lawarg.task.domain;

import java.time.Instant;
import java.util.UUID;

/** 经人工确认、绑定不可变文书修订的半开码点区间。 */
public record ReasonScope(
        UUID id,
        UUID documentRevisionId,
        int startCp,
        int endCp,
        UUID confirmedBy,
        Instant confirmedAt,
        String scopeHash) {
}
