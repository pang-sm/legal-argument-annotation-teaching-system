package com.nju.lawarg.common.port;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.UUID;

/** Frozen version references and adjudication evidence used by authorized result readers. */
public interface ResultEvidencePort {
    record Segmentation(UUID scopeId, String contentHash, UUID parentId, UUID confirmedBy) {}

    record ProposalSource(UUID proposalId, UUID ownerId, UUID scopeId, UUID guideVersionId,
                                 long revision, String contentHash, String decisionNote) {}

    record ValidityEvent(String state, String reasonCode, UUID basisId, UUID changedBy, String createdAt) {}

    record FinalEvidence(UUID finalizedBy, UUID previousSnapshotId, UUID replacementId,
                                Long decisionBoundary, JsonNode reviews, JsonNode decisionIds) {}

    record ComparisonEvidence(UUID id, long revision, int sourceCount, List<ComparisonSource> sources) {}

    record ComparisonSource(UUID snapshotId, UUID ownerId, String contentHash, String submittedAt) {}

    Segmentation segmentation(UUID id);
    List<ProposalSource> proposalSources(UUID unifiedId);
    List<ValidityEvent> validityHistory(UUID id);
    FinalEvidence finalEvidence(UUID id);
    ComparisonEvidence comparisonEvidence(UUID finalId, boolean includeSources);
    Long sourceDraftRevision(UUID taskId, UUID snapshotId);
    List<JsonNode> decisions(UUID finalId, UUID taskId, UUID segId, Long boundary);
}
