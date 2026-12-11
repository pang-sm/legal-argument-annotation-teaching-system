package com.nju.lawarg.annotation.api;


import com.nju.lawarg.annotation.application.SegmentationService;
import com.nju.lawarg.annotation.application.SegmentationMigrationAdvisor;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.annotation.domain.MetricDefinition;
import com.nju.lawarg.common.IfMatch;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tasks/{taskId}")
public class SegmentationController {

    public record SaveProposalRequest(List<SegmentationService.SpanInput> spans) {
    }

    public record ProposalFeedbackRequest(String note) {}

    public record MetricRequest(UUID definitionId, List<UUID> proposalIds, BigDecimal value, String evidence) {
    }

    public record UnifiedRequest(List<UUID> proposalIds, List<SegmentationService.SpanInput> spans,
                                 UUID metricId, String reason, UUID operationId) {
    }

    private final SegmentationService segmentation;

    public SegmentationController(SegmentationService segmentation) {
        this.segmentation = segmentation;
    }

    @GetMapping("/segmentation-proposals/me")
    public ResponseEntity<SegmentationService.ProposalView> getOwn(@PathVariable UUID taskId) {
        var view = segmentation.getOwnProposal(taskId);
        return ResponseEntity.ok().eTag(String.valueOf(view.revision())).body(view);
    }

    @PutMapping("/segmentation-proposals/me")
    public ResponseEntity<SegmentationService.ProposalView> save(
            @PathVariable UUID taskId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch,
            @RequestBody SaveProposalRequest request) {
        long revision = IfMatch.draftRevision(ifMatch, ifNoneMatch);
        if (revision == 0 && ifNoneMatch == null) {
            throw new ApiException(org.springframework.http.HttpStatus.PRECONDITION_REQUIRED,
                    "INITIAL_PROPOSAL_PRECONDITION", "首次保存提案须携带 If-None-Match: *");
        }
        var view = IfMatch.precondition(() -> segmentation.saveProposal(taskId, request.spans(), revision));
        return ResponseEntity.ok().eTag(String.valueOf(view.revision())).body(view);
    }

    @PostMapping({"/segmentation-proposals/me/submit", "/segmentation-proposals/submit"})
    public ResponseEntity<SegmentationService.ProposalSubmission> submit(@PathVariable UUID taskId,
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        long revision = IfMatch.require(ifMatch);
        UUID operation = OperationReceipts.requireOperation(key);
        if (body != null && !body.isEmpty()) throw ApiException.badRequest("提交条件应通过请求头传递");
        var result = IfMatch.precondition(() -> segmentation.submitProposal(taskId, revision, operation));
        return ResponseEntity.ok().eTag(Long.toString(result.revision())).body(result);
    }

    @PostMapping("/segmentation-proposals/{proposalId}/feedback")
    public ResponseEntity<?> returnProposal(@PathVariable UUID taskId, @PathVariable UUID proposalId,
            @RequestBody ProposalFeedbackRequest body,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        long revision = IfMatch.require(ifMatch);
        UUID operation = OperationReceipts.requireOperation(key);
        return ResponseEntity.status(201).body(IfMatch.precondition(
                () -> segmentation.returnProposal(taskId, proposalId, body.note(), revision, operation)));
    }

    @PostMapping("/segmentation-proposals/me/revisions")
    public ResponseEntity<SegmentationService.ProposalView> reviseProposal(@PathVariable UUID taskId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        long revision = IfMatch.require(ifMatch);
        UUID operation = OperationReceipts.requireOperation(key);
        var view = IfMatch.precondition(() -> segmentation.reviseOwnProposal(taskId, revision, operation));
        return ResponseEntity.status(201).eTag(Long.toString(view.revision())).body(view);
    }

    @GetMapping("/unified-segments")
    public List<SegmentationService.SpanView> unifiedSegments(@PathVariable UUID taskId) {
        return segmentation.unifiedSegments(taskId);
    }

    @GetMapping("/segmentation-comparison")
    public SegmentationService.SegmentationComparison comparison(@PathVariable UUID taskId) {
        return segmentation.segmentationComparison(taskId);
    }

    @GetMapping("/segmentation-migration-advice")
    public SegmentationMigrationAdvisor.Advice migrationAdvice(@PathVariable UUID taskId,
            @RequestParam UUID oldSegVersionId, @RequestParam UUID newSegVersionId) {
        return segmentation.migrationAdvice(taskId, oldSegVersionId, newSegVersionId);
    }

    @GetMapping("/segmentation-proposals")
    public PageView<SegmentationService.ProposalSummary> list(@PathVariable UUID taskId,
            @RequestParam(required = false) UUID ownerId, @RequestParam(required = false) String state,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        return segmentation.listProposals(taskId, ownerId, state, new PageRequest(page, pageSize));
    }

    @GetMapping("/unified-segmentations")
    public PageView<SegmentationService.UnifiedHistory> unifiedHistory(@PathVariable UUID taskId,
            @RequestParam(required = false) UUID versionId,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        return segmentation.unifiedHistory(taskId, versionId, new PageRequest(page, pageSize));
    }

    @GetMapping("/metric-definitions")
    public List<MetricDefinition> definitions(@PathVariable UUID taskId) {
        return segmentation.definitions(taskId);
    }

    @GetMapping("/metrics")
    public List<SegmentationService.MetricView> metrics(@PathVariable UUID taskId) {
        return segmentation.listMetrics(taskId);
    }

    @PostMapping("/metrics")
    public SegmentationService.MetricView recordMetric(@PathVariable UUID taskId,
                                                       @RequestBody MetricRequest request) {
        return segmentation.recordMetric(taskId, request.definitionId(), request.proposalIds(),
                request.value(), request.evidence());
    }

    @PostMapping("/unified-segmentations")
    public ResponseEntity<SegmentationService.UnifiedResult> confirmUnified(
            @PathVariable UUID taskId, @RequestBody UnifiedRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        long revision = IfMatch.require(ifMatch);
        UUID operation = OperationReceipts.requireOperation(key);
        if (request.operationId() != null) throw ApiException.badRequest("统一切割操作键须通过请求头传递");
        var result = IfMatch.precondition(() -> segmentation.confirmUnified(taskId, request.proposalIds(),
                request.spans(), request.metricId(), request.reason(), operation, revision));
        var response = ResponseEntity.ok();
        if (result.revision() != null) {
            response.eTag(String.valueOf(result.revision()));
        }
        return response.body(result);
    }
}
