package com.nju.lawarg.adjudication.application;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.UUID;

/** 裁定输入。采纳只允许引用真实来源；重标必须给出合法新值；撤销必须引用前序决定。 */
public record DecisionInput(
        String targetKind,
        String targetKey,
        UUID sourceSnapshotId,
        String sourceItemId,
        JsonNode newValue,
        String action,
        String reason,
        UUID previousDecisionId,
        Long expectedRevision,
        UUID operationId,
        @com.fasterxml.jackson.annotation.JsonAlias("segVersionId") UUID expectedSegVersionId,
        UUID expectedComparisonRoundId) {

    public DecisionInput withCondition(long revision, UUID operation) {
        return new DecisionInput(targetKind, targetKey, sourceSnapshotId, sourceItemId, newValue, action,
                reason, previousDecisionId, revision, operation, expectedSegVersionId, expectedComparisonRoundId);
    }

    public DecisionInput(String targetKind, String targetKey, UUID sourceSnapshotId, String sourceItemId,
                         JsonNode newValue, String action, String reason, UUID previousDecisionId,
                         Long expectedRevision, UUID operationId) {
        this(targetKind, targetKey, sourceSnapshotId, sourceItemId, newValue, action, reason,
                previousDecisionId, expectedRevision, operationId, null, null);
    }
}
