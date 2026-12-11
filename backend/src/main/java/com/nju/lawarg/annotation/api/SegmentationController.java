package com.nju.lawarg.annotation.api;


import com.nju.lawarg.annotation.application.SegmentationService;
import com.nju.lawarg.annotation.application.SegmentationMigrationAdvisor;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.IdempotencyKey;
import com.nju.lawarg.annotation.domain.MetricDefinition;
import com.nju.lawarg.common.IfMatch;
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

    public record SubmitProposalRequest(Long revision, UUID operationId) {
    }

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
        var view = IfMatch.precondition(() -> segmentation.saveProposal(taskId, request.spans(), revision));
        return ResponseEntity.ok().eTag(String.valueOf(view.revision())).body(view);
    }

    @PostMapping("/segmentation-proposals/submit")
    public Map<String, Object> submit(@PathVariable UUID taskId,
                                      @RequestBody(required = false) SubmitProposalRequest request,
                                      @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                      @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        Long legacyRevision = request == null ? null : request.revision();
        UUID legacyOperation = request == null ? null : request.operationId();
        // Compatibility for clients which already send an explicit body revision.
        if (ifMatch == null && legacyRevision != null) {
            return segmentation.submitProposal(taskId, legacyRevision, IdempotencyKey.resolve(key, legacyOperation));
        }
        long revision = IfMatch.require(ifMatch);
        if (legacyRevision != null && legacyRevision != revision) {
            throw ApiException.badRequest("If-Match 与请求正文修订号不一致");
        }
        UUID operation = IdempotencyKey.resolve(key, legacyOperation);
        return IfMatch.precondition(() -> segmentation.submitProposal(taskId, revision, operation));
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
    public List<SegmentationService.ProposalSummary> list(@PathVariable UUID taskId) {
        return segmentation.listProposals(taskId);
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
        UUID operation = IdempotencyKey.resolve(key, request.operationId());
        var result = IfMatch.precondition(() -> segmentation.confirmUnified(taskId, request.proposalIds(),
                request.spans(), request.metricId(), request.reason(), operation, revision));
        var response = ResponseEntity.ok();
        if (result.revision() != null) {
            response.eTag(String.valueOf(result.revision()));
        }
        return response.body(result);
    }
}
