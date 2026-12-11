package com.nju.lawarg.adjudication.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.adjudication.application.AdjudicationDraftView;
import com.nju.lawarg.adjudication.application.AdjudicationService;
import com.nju.lawarg.adjudication.application.DecisionInput;
import com.nju.lawarg.adjudication.application.ComparisonRoundService;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.IfMatch;
import com.nju.lawarg.common.IdempotencyKey;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import com.nju.lawarg.adjudication.domain.ReviewIssue;
import com.nju.lawarg.common.Json;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class AdjudicationController {

    public record ComparisonRequest(List<UUID> snapshotIds, UUID segVersionId) {
    }

    public record RevokeRequest(String reason, Long expectedRevision, UUID operationId) {
    }

    public record GraphConfirmRequest(String reason, Long expectedRevision, UUID expectedSegVersionId,
                                      UUID expectedComparisonRoundId) {
    }

    public record ReviewRequest(JsonNode objectRef, String question, UUID segVersionId, UUID operationId) {
    }

    public record OpinionRequest(String opinion, String confirmedPerson, String evidence,
                                 Long expectedRevision, UUID operationId) {
    }

    public record FinalizeRequest(Long draftRevision, Boolean graphConfirmed, UUID operationId,
                                  UUID segVersionId, UUID expectedComparisonRoundId) {
    }

    public record FreezeRequest(List<UUID> snapshotIds, Long expectedTaskRevision, UUID operationId) {}
    public record WithdrawalRequest(String reason) {}

    private final AdjudicationService adjudication;
    private final ComparisonRoundService comparisonRounds;

    public AdjudicationController(AdjudicationService adjudication, ComparisonRoundService comparisonRounds) {
        this.adjudication = adjudication;
        this.comparisonRounds = comparisonRounds;
    }

    @GetMapping("/tasks/{taskId}/comparison-rounds")
    public ResponseEntity<ComparisonRoundService.RoundList> comparisonRounds(@PathVariable UUID taskId) {
        // A new independent submission changes this projection without updating the task revision.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .body(comparisonRounds.list(taskId));
    }

    @PostMapping("/tasks/{taskId}/comparison-rounds")
    public ComparisonRoundService.RoundView freeze(@PathVariable UUID taskId,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @RequestHeader(name = "Idempotency-Key", required = false) String operationKey,
            @RequestBody FreezeRequest request) {
        long revision = ifMatch == null && request.expectedTaskRevision() != null
                ? request.expectedTaskRevision() : IfMatch.require(ifMatch);
        if (request.expectedTaskRevision() != null && request.expectedTaskRevision() != revision) {
            throw ApiException.badRequest("If-Match 与 expectedTaskRevision 不一致");
        }
        UUID operation = IdempotencyKey.resolve(operationKey, request.operationId());
        return ifMatch == null ? comparisonRounds.freeze(taskId, request.snapshotIds(), revision, operation)
                : IfMatch.precondition(() -> comparisonRounds.freeze(taskId, request.snapshotIds(), revision, operation));
    }

    @PostMapping("/tasks/{taskId}/snapshots/{snapshotId}/withdrawal")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdraw(@PathVariable UUID taskId, @PathVariable UUID snapshotId, @RequestBody WithdrawalRequest request) {
        comparisonRounds.withdraw(taskId, snapshotId, request.reason());
    }

    @PostMapping("/tasks/{taskId}/comparisons")
    public AdjudicationService.ComparisonResult compare(@PathVariable UUID taskId,
                                                        @RequestBody(required = false) ComparisonRequest request) {
        return adjudication.compare(taskId, request == null ? null : request.snapshotIds(),
                request == null ? null : request.segVersionId());
    }

    @GetMapping("/tasks/{taskId}/adjudication-draft")
    public ResponseEntity<AdjudicationDraftView> draft(@PathVariable UUID taskId) {
        var result = adjudication.getDraft(taskId);
        return ResponseEntity.ok().eTag(Long.toString(result.revision())).body(result);
    }

    @PostMapping("/tasks/{taskId}/decisions")
    public ResponseEntity<AdjudicationDraftView> decide(@PathVariable UUID taskId, @RequestBody DecisionInput input,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        var result = conditionedDecision(taskId, input, ifMatch, key);
        return ResponseEntity.ok().eTag(Long.toString(result.revision())).body(result);
    }

    @PostMapping("/decisions/{decisionId}/revoke")
    public ResponseEntity<AdjudicationDraftView> revoke(@PathVariable UUID decisionId, @RequestBody RevokeRequest request,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        var decision = adjudication.findDecisionForRevoke(decisionId);
        var input = new DecisionInput(decision.targetKind(), decision.targetKey(), null, null, null, "REVOKE",
                request.reason() == null ? "撤销原裁定" : request.reason(), decisionId,
                request.expectedRevision(), request.operationId());
        var result = conditionedDecision(decision.taskId(), input, ifMatch, key);
        return ResponseEntity.ok().eTag(Long.toString(result.revision())).body(result);
    }

    private AdjudicationDraftView conditionedDecision(UUID taskId, DecisionInput input, String ifMatch, String key) {
        long revision = conditionalRevision(ifMatch, input.expectedRevision());
        UUID operation = requiredOperation(key, input.operationId());
        return IfMatch.precondition(() -> adjudication.decide(taskId, input.withCondition(revision, operation)));
    }

    private static long conditionalRevision(String ifMatch, Long bodyRevision) {
        long revision = IfMatch.require(ifMatch);
        if (bodyRevision != null && bodyRevision != revision) {
            throw ApiException.badRequest("If-Match 与请求修订号不一致");
        }
        return revision;
    }

    private static UUID requiredOperation(String header, UUID bodyOperation) {
        UUID operation = OperationReceipts.requireOperation(header);
        if (bodyOperation != null && !operation.equals(bodyOperation)) {
            throw ApiException.badRequest("Idempotency-Key 与 operationId 不一致");
        }
        return operation;
    }

    @PostMapping("/tasks/{taskId}/graph-confirmation")
    public AdjudicationDraftView confirmGraph(@PathVariable UUID taskId,
                                              @RequestBody GraphConfirmRequest request) {
        return adjudication.confirmGraph(taskId, request.reason(), request.expectedRevision(), request.expectedSegVersionId(),
                request.expectedComparisonRoundId());
    }

    @PostMapping("/tasks/{taskId}/review-issues")
    public ResponseEntity<ReviewIssue> createReview(@PathVariable UUID taskId, @RequestBody ReviewRequest request,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        UUID operation = requiredOperation(key, request.operationId());
        if (request.objectRef() != null && !request.objectRef().isObject()) {
            throw ApiException.unprocessable("INVALID_REVIEW_OBJECT", "复核对象应为有效的对象引用");
        }
        String objectRef = request.objectRef() == null ? "{}" : Json.write(request.objectRef());
        var result = adjudication.createReview(taskId, objectRef, request.question(), request.segVersionId(), operation);
        return ResponseEntity.ok().eTag(Long.toString(result.revision())).body(result);
    }

    @GetMapping("/tasks/{taskId}/review-issues")
    public PageView<ReviewIssue> reviews(@PathVariable UUID taskId,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) UUID segVersionId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return adjudication.listReviews(taskId, state, segVersionId, new PageRequest(page, pageSize));
    }

    @PostMapping("/review-issues/{issueId}/opinion")
    public ResponseEntity<ReviewIssue> recordOpinion(@PathVariable UUID issueId, @RequestBody OpinionRequest request,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        long revision = conditionalRevision(ifMatch, request.expectedRevision());
        UUID operation = requiredOperation(key, request.operationId());
        var result = IfMatch.precondition(() -> adjudication.recordReview(issueId, request.opinion(),
                request.confirmedPerson(), request.evidence(), revision, operation));
        return ResponseEntity.ok().eTag(Long.toString(result.revision())).body(result);
    }

    @PostMapping("/tasks/{taskId}/finalizations")
    public AdjudicationService.FinalizeResult finalizeTask(@PathVariable UUID taskId, @RequestBody FinalizeRequest request,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        long revision = conditionalRevision(ifMatch, request.draftRevision());
        UUID operation = requiredOperation(key, request.operationId());
        boolean graphConfirmed = Boolean.TRUE.equals(request.graphConfirmed());
        return IfMatch.precondition(() -> adjudication.finalizeTask(taskId, revision, graphConfirmed, operation,
                request.segVersionId(), request.expectedComparisonRoundId()));
    }
}
