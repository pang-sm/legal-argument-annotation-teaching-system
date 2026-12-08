package com.nju.lawarg.adjudication.application;

import com.nju.lawarg.argument.application.ValidationResult;
import com.nju.lawarg.argument.domain.ArgumentPayload;
import com.nju.lawarg.argument.graph.GraphView;

import java.util.List;
import java.util.Map;

public record AdjudicationDraftView(
        String segVersionId,
        String guideVersionId,
        long revision,
        boolean graphConfirmed,
        List<ArgumentPayload.ElementInput> elements,
        List<ArgumentPayload.RelationNodeInput> relationNodes,
        List<String> roots,
        List<String> expressions,
        GraphView graph,
        List<ValidationResult.Issue> warnings,
        Map<String, String> elementSources,
        List<DecisionView> decisions,
        List<SubmissionColumn> submissions,
        int pendingReviews,
        String validity,
        long taskRevision) {

    public record DecisionView(String id, String targetKind, String targetKey, String action,
                               String sourceSnapshotId, String sourceItemId, String decidedValue,
                               String reason, String decidedBy, String createdAt,
                               String previousDecisionId) {
    }

    public record SubmissionColumn(String snapshotId, String ownerId, String ownerName,
                                   String submittedAt, String contentHash,
                                   Map<String, String> labels,
                                   List<String> expressions, List<String> rootNodeIds,
                                   boolean valid) {
    }
}
