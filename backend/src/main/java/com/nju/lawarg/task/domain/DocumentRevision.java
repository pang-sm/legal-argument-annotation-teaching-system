package com.nju.lawarg.task.domain;

import com.nju.lawarg.common.port.ScopeReadPort.RedactionEvidence;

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
        Instant createdAt,
        UUID revisedBy,
        String redactionScope,
        String redactionNote) {

    public DocumentRevision(UUID id, UUID documentId, UUID sourceFileId, int revisionNo, String frozenText,
                            String textHash, String parseNote, Instant createdAt) {
        this(id, documentId, sourceFileId, revisionNo, frozenText, textHash, parseNote, createdAt, null, null, null);
    }

    public RedactionEvidence redaction() {
        return redactionScope == null ? RedactionEvidence.unrecorded()
                : new RedactionEvidence(true, redactionScope, redactionNote, revisedBy, createdAt);
    }
}
