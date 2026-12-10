package com.nju.lawarg.annotation.api;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.annotation.application.SegmentationService;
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
            @RequestBody SaveProposalRequest request) {
        long revision = IfMatch.parse(ifMatch);
        var view = segmentation.saveProposal(taskId, request.spans(), revision);
        return ResponseEntity.ok().eTag(String.valueOf(view.revision())).body(view);
    }

    @PostMapping("/segmentation-proposals/submit")
    public Map<String, Object> submit(@PathVariable UUID taskId,
                                      @RequestBody SubmitProposalRequest request) {
        if (request.operationId() == null) {
            throw com.nju.lawarg.common.ApiException.invalid(ErrorCodes.MISSING_OPERATION_ID,
                    "提交必须携带 operationId");
        }
        return segmentation.submitProposal(taskId, request.revision() == null ? 0 : request.revision(),
                request.operationId());
    }

    @GetMapping("/unified-segments")
    public List<SegmentationService.SpanView> unifiedSegments(@PathVariable UUID taskId) {
        return segmentation.unifiedSegments(taskId);
    }

    @GetMapping("/segmentation-comparison")
    public SegmentationService.SegmentationComparison comparison(@PathVariable UUID taskId) {
        return segmentation.segmentationComparison(taskId);
    }

    @GetMapping("/segmentation-proposals")
    public List<SegmentationService.ProposalSummary> list(@PathVariable UUID taskId) {
        return segmentation.listProposals(taskId);
    }

    @GetMapping("/metric-definitions")
    public List<MetricDefinition> definitions() {
        return segmentation.definitions();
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
    public SegmentationService.UnifiedResult confirmUnified(@PathVariable UUID taskId,
                                                            @RequestBody UnifiedRequest request) {
        if (request.operationId() == null) {
            throw com.nju.lawarg.common.ApiException.invalid(ErrorCodes.MISSING_OPERATION_ID,
                    "统一切割确认必须携带 operationId");
        }
        return segmentation.confirmUnified(taskId, request.proposalIds(), request.spans(),
                request.metricId(), request.reason(), request.operationId());
    }
}
