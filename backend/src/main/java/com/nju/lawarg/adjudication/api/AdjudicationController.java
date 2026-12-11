package com.nju.lawarg.adjudication.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nju.lawarg.adjudication.application.AdjudicationDraftView;
import com.nju.lawarg.adjudication.application.AdjudicationService;
import com.nju.lawarg.adjudication.application.DecisionInput;
import com.nju.lawarg.adjudication.application.ComparisonRoundService;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.IfMatch;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestHeader;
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

    public record RevokeRequest(String reason) {
    }

    public record GraphConfirmRequest(String reason, UUID expectedSegVersionId, UUID expectedComparisonRoundId) {
    }

    public record ReviewRequest(JsonNode objectRef, String question, UUID segVersionId) {
    }

    public record OpinionRequest(String opinion, String confirmedPerson, String evidence) {
    }

    public record FinalizeRequest(Boolean graphConfirmed, UUID segVersionId, UUID expectedComparisonRoundId) {
    }

    public record FreezeRequest(List<UUID> snapshotIds) {}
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
    public ResponseEntity<ComparisonRoundService.RoundView> freeze(@PathVariable UUID taskId,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @RequestHeader(name = "Idempotency-Key", required = false) String operationKey,
            @RequestBody JsonNode body) {
        long revision = IfMatch.require(ifMatch);
        UUID operation = OperationReceipts.requireOperation(operationKey);
        var request = headerOnlyRequest(body, FreezeRequest.class);
        var result = IfMatch.precondition(() -> comparisonRounds.freeze(taskId, request.snapshotIds(), revision, operation));
        // A successful freeze advances the task once. Replays carry the same resulting ETag.
        return ResponseEntity.ok().eTag(Long.toString(revision + 1)).body(result);
    }

    @PostMapping("/tasks/{taskId}/snapshots/{snapshotId}/withdrawal")
    public ResponseEntity<Void> withdraw(@PathVariable UUID taskId, @PathVariable UUID snapshotId,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @RequestHeader(name = "Idempotency-Key", required = false) String key,
            @RequestBody JsonNode body) {
        long revision = IfMatch.require(ifMatch);
        UUID operation = OperationReceipts.requireOperation(key);
        var request = headerOnlyRequest(body, WithdrawalRequest.class);
        long next = IfMatch.precondition(() -> comparisonRounds.withdraw(taskId, snapshotId, request.reason(),
                revision, operation));
        return ResponseEntity.noContent().eTag(Long.toString(next)).build();
    }

    @PostMapping("/tasks/{taskId}/comparisons")
    public AdjudicationService.ComparisonResult compare(@PathVariable UUID taskId,
                                                        @RequestBody(required = false) ComparisonRequest request) {
        return adjudication.compare(taskId, request == null ? null : request.snapshotIds(),
                request == null ? null : request.segVersionId());
    }

    @GetMapping("/tasks/{taskId}/adjudication-draft")
    public ResponseEntity<?> draft(@PathVariable UUID taskId) {
        var result = adjudication.getDraft(taskId);
        if (result.initialized()) {
            return ResponseEntity.ok().eTag(Long.toString(result.workspace().revision())).body(result.workspace());
        }
        // Keep the comparison workspace readable while the first decision is still pending.
        ObjectNode body = result.workspace() == null ? Json.object()
                : Json.mapper().valueToTree(result.workspace());
        if (result.workspace() == null) {
            body.put("revision", 0);
            body.put("guideVersionId", result.guideVersionId().toString());
            body.put("taskRevision", result.taskRevision());
            body.putNull("segVersionId");
        }
        body.putNull("draft");
        return ResponseEntity.ok().eTag("0").body(body);
    }

    @PostMapping("/tasks/{taskId}/decisions")
    public ResponseEntity<AdjudicationDraftView> decide(@PathVariable UUID taskId, @RequestBody JsonNode body,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        long revision = IfMatch.require(ifMatch);
        UUID operation = OperationReceipts.requireOperation(key);
        var input = headerOnlyRequest(body, DecisionInput.class).withCondition(revision, operation);
        var result = IfMatch.precondition(() -> adjudication.decide(taskId, input));
        return ResponseEntity.ok().eTag(Long.toString(result.revision())).body(result);
    }

    @PostMapping("/decisions/{decisionId}/revoke")
    public ResponseEntity<AdjudicationDraftView> revoke(@PathVariable UUID decisionId, @RequestBody JsonNode body,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        long revision = IfMatch.require(ifMatch);
        UUID operation = OperationReceipts.requireOperation(key);
        var request = headerOnlyRequest(body, RevokeRequest.class);
        var decision = adjudication.findDecisionForRevoke(decisionId);
        var input = new DecisionInput(decision.targetKind(), decision.targetKey(), null, null, null, "REVOKE",
                request.reason() == null ? "撤销原裁定" : request.reason(), decisionId,
                revision, operation);
        var result = IfMatch.precondition(() -> adjudication.decide(decision.taskId(), input));
        return ResponseEntity.ok().eTag(Long.toString(result.revision())).body(result);
    }

    private static <T> T headerOnlyRequest(JsonNode body, Class<T> type) {
        if (body == null || !body.isObject()) {
            throw ApiException.badRequest("裁定请求须为 JSON 对象");
        }
        if (body.has("revision") || body.has("expectedRevision") || body.has("draftRevision")
                || body.has("finalDraftRevision") || body.has("expectedTaskRevision") || body.has("operationId")) {
            throw ApiException.badRequest("版本修订号与操作键须通过 If-Match 和 Idempotency-Key 请求头提交");
        }
        try {
            return Json.mapper().treeToValue(body, type);
        } catch (JsonProcessingException invalid) {
            throw ApiException.badRequest("裁定请求字段格式无效");
        }
    }

    @PostMapping("/tasks/{taskId}/graph-confirmation")
    public ResponseEntity<AdjudicationDraftView> confirmGraph(@PathVariable UUID taskId, @RequestBody JsonNode body,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        long revision = IfMatch.require(ifMatch);
        UUID operation = OperationReceipts.requireOperation(key);
        var request = headerOnlyRequest(body, GraphConfirmRequest.class);
        var result = IfMatch.precondition(() -> adjudication.confirmGraph(taskId, request.reason(), revision, operation,
                request.expectedSegVersionId(), request.expectedComparisonRoundId()));
        return ResponseEntity.ok().eTag(Long.toString(result.revision())).body(result);
    }

    @PostMapping("/tasks/{taskId}/review-issues")
    public ResponseEntity<ReviewIssue> createReview(@PathVariable UUID taskId, @RequestBody JsonNode body,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        UUID operation = OperationReceipts.requireOperation(key);
        var request = headerOnlyRequest(body, ReviewRequest.class);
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
    public ResponseEntity<ReviewIssue> recordOpinion(@PathVariable UUID issueId, @RequestBody JsonNode body,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        long revision = IfMatch.require(ifMatch);
        UUID operation = OperationReceipts.requireOperation(key);
        var request = headerOnlyRequest(body, OpinionRequest.class);
        var result = IfMatch.precondition(() -> adjudication.recordReview(issueId, request.opinion(),
                request.confirmedPerson(), request.evidence(), revision, operation));
        return ResponseEntity.ok().eTag(Long.toString(result.revision())).body(result);
    }

    @PostMapping("/tasks/{taskId}/finalizations")
    public AdjudicationService.FinalizeResult finalizeTask(@PathVariable UUID taskId, @RequestBody JsonNode body,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        long revision = IfMatch.require(ifMatch);
        UUID operation = OperationReceipts.requireOperation(key);
        var request = headerOnlyRequest(body, FinalizeRequest.class);
        boolean graphConfirmed = Boolean.TRUE.equals(request.graphConfirmed());
        return IfMatch.precondition(() -> adjudication.finalizeTask(taskId, revision, graphConfirmed, operation,
                request.segVersionId(), request.expectedComparisonRoundId()));
    }
}
