package com.nju.lawarg.task.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record TaskView(
        UUID id,
        String name,
        String kind,
        String demoState,
        String documentType,
        String documentTitle,
        boolean answerPublic,
        UUID guideVersionId,
        String guideVersionCode,
        UUID scopeId,
        int scopeStartCp,
        int scopeEndCp,
        int reasonLengthCp,
        String myRole,
        long revision,
        UUID activeSegId,
        UUID currentFinalId,
        UUID publishedDemoId,
        UUID demoPreparedId,
        Long demoPreparedRevision,
        boolean unifiedConfirmed,
        boolean finalExists,
        int annotatorCount,
        int submittedCount,
        int pendingReviews,
        boolean canAnnotate,
        boolean canAdjudicate,
        String comparisonRoundState,
        Boolean myDraftSubmitted,
        String myProposalState,
        List<MemberView> members,
        Instant createdAt) {

    public record MemberView(UUID userId, String displayName, String loginName, String memberKind,
                             boolean active, Instant assignedAt) {
    }
}
