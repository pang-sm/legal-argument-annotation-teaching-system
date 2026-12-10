package com.nju.lawarg.adjudication.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.adjudication.application.AdjudicationDraftView;
import com.nju.lawarg.adjudication.application.AdjudicationService;
import com.nju.lawarg.adjudication.application.DecisionInput;
import com.nju.lawarg.adjudication.domain.ReviewIssue;
import com.nju.lawarg.common.Json;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class AdjudicationController {

    public record ComparisonRequest(List<UUID> snapshotIds) {
    }

    public record RevokeRequest(String reason, Long expectedRevision) {
    }

    public record GraphConfirmRequest(String reason, Long expectedRevision, UUID expectedSegVersionId) {
    }

    public record ReviewRequest(JsonNode objectRef, String question) {
    }

    public record OpinionRequest(String opinion, String confirmedPerson, String evidence) {
    }

    public record FinalizeRequest(Long draftRevision, Boolean graphConfirmed, UUID operationId) {
    }

    private final AdjudicationService adjudication;

    public AdjudicationController(AdjudicationService adjudication) {
        this.adjudication = adjudication;
    }

    @PostMapping("/tasks/{taskId}/comparisons")
    public AdjudicationService.ComparisonResult compare(@PathVariable UUID taskId,
                                                        @RequestBody(required = false) ComparisonRequest request) {
        return adjudication.compare(taskId, request == null ? null : request.snapshotIds());
    }

    @GetMapping("/tasks/{taskId}/adjudication-draft")
    public AdjudicationDraftView draft(@PathVariable UUID taskId) {
        return adjudication.getDraft(taskId);
    }

    @PostMapping("/tasks/{taskId}/decisions")
    public AdjudicationDraftView decide(@PathVariable UUID taskId, @RequestBody DecisionInput input) {
        return adjudication.decide(taskId, input);
    }

    @PostMapping("/decisions/{decisionId}/revoke")
    public AdjudicationDraftView revoke(@PathVariable UUID decisionId,
                                        @RequestBody RevokeRequest request) {
        var decision = adjudication.findDecisionForRevoke(decisionId);
        return adjudication.decide(decision.taskId(), new DecisionInput(
                decision.targetKind(), decision.targetKey(), null, null, null, "REVOKE",
                request.reason() == null ? "撤销原裁定" : request.reason(), decisionId,
                request.expectedRevision(), null));
    }

    @PostMapping("/tasks/{taskId}/graph-confirmation")
    public AdjudicationDraftView confirmGraph(@PathVariable UUID taskId,
                                              @RequestBody GraphConfirmRequest request) {
        return adjudication.confirmGraph(taskId, request.reason(), request.expectedRevision(), request.expectedSegVersionId());
    }

    @PostMapping("/tasks/{taskId}/review-issues")
    public ReviewIssue createReview(@PathVariable UUID taskId, @RequestBody ReviewRequest request) {
        String objectRef = request.objectRef() == null ? "{}" : Json.write(request.objectRef());
        return adjudication.createReview(taskId, objectRef, request.question());
    }

    @GetMapping("/tasks/{taskId}/review-issues")
    public List<ReviewIssue> reviews(@PathVariable UUID taskId) {
        return adjudication.listReviews(taskId);
    }

    @PostMapping("/review-issues/{issueId}/opinion")
    public ReviewIssue recordOpinion(@PathVariable UUID issueId, @RequestBody OpinionRequest request) {
        return adjudication.recordReview(issueId, request.opinion(), request.confirmedPerson(),
                request.evidence());
    }

    @PostMapping("/tasks/{taskId}/finalizations")
    public AdjudicationService.FinalizeResult finalizeTask(@PathVariable UUID taskId,
                                                           @RequestBody FinalizeRequest request) {
        return adjudication.finalizeTask(taskId,
                request.draftRevision() == null ? 0 : request.draftRevision(),
                Boolean.TRUE.equals(request.graphConfirmed()), request.operationId());
    }
}
