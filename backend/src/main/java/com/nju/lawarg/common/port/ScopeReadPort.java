package com.nju.lawarg.common.port;

import java.time.Instant;
import java.util.UUID;

/** 裁判理由范围的只读投影，供教学活动读取案例范围。 */
public interface ScopeReadPort {

    record ScopeView(UUID scopeId, UUID documentId, String documentType, String documentTitle,
                     boolean answerPublic, String frozenText, int startCp, int endCp, String scopeHash) {
        public String reasonText() {
            return com.nju.lawarg.common.CodePoints.substring(frozenText, startCp, endCp);
        }
    }

    record ScopeEvidence(ScopeView scope, UUID revisionId, int revisionNo, String textHash, String sourceUri,
                         Instant confirmedAt, com.fasterxml.jackson.databind.JsonNode caseMetadata,
                         RedactionEvidence redaction) {
        public ScopeEvidence(ScopeView scope, UUID revisionId, int revisionNo, String textHash, String sourceUri,
                             Instant confirmedAt, com.fasterxml.jackson.databind.JsonNode caseMetadata) {
            this(scope, revisionId, revisionNo, textHash, sourceUri, confirmedAt, caseMetadata, RedactionEvidence.unrecorded());
        }
    }

    record RedactionEvidence(boolean applied, String scope, String note, UUID recordedBy, Instant recordedAt) {
        public static RedactionEvidence unrecorded() {
            return new RedactionEvidence(false, null, null, null, null);
        }
    }

    ScopeEvidence evidence(UUID scopeId);

    ScopeView scope(UUID scopeId);

    ScopeView teachingSource(UUID scopeId, UUID teacherId);
}
