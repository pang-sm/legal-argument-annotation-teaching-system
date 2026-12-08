package com.nju.lawarg.task.domain;

import java.time.Instant;
import java.util.UUID;

/** 一次不可变的冻结核文。修正原文必须生成新修订，不原地修改。 */
public record DocumentRevision(
        UUID id,
        UUID documentId,
        UUID sourceFileId,
        int revisionNo,
        String frozenText,
        String textHash,
        String parseNote,
        Instant createdAt) {
}
