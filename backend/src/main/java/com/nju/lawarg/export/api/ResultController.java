package com.nju.lawarg.export.api;

import com.nju.lawarg.common.ErrorCodes;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.IdempotencyKey;
import com.nju.lawarg.export.application.ExportFailureRecorder;
import com.nju.lawarg.export.application.ExportService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tasks/{taskId}")
public class ResultController {

    public record ExportRequest(UUID snapshotId, String format, UUID operationId) {
    }

    private final ExportService exports;
    private final ExportFailureRecorder failureRecorder;

    public ResultController(ExportService exports, ExportFailureRecorder failureRecorder) {
        this.exports = exports;
        this.failureRecorder = failureRecorder;
    }

    @GetMapping("/results/{snapshotId}")
    public Map<String, Object> result(@PathVariable UUID taskId, @PathVariable UUID snapshotId) {
        ExportService.ResultBundle bundle = exports.result(taskId, snapshotId);
        return Map.of(
                "result", bundle.json(),
                "svg", bundle.svg(),
                "graph", bundle.graph(),
                "valid", bundle.valid(),
                "warnings", bundle.warnings().stream().map(w -> Map.of(
                        "code", w.code(), "message", w.message(),
                        "guideSection", w.guideSection() == null ? "" : w.guideSection())).toList());
    }

    @GetMapping("/results/{snapshotId}/json")
    public ObjectNode resultJson(@PathVariable UUID taskId, @PathVariable UUID snapshotId) {
        return currentResult(taskId, snapshotId).json();
    }

    @GetMapping("/results/{snapshotId}/svg")
    public ResponseEntity<String> resultSvg(@PathVariable UUID taskId, @PathVariable UUID snapshotId) {
        ExportService.ResultBundle bundle = currentResult(taskId, snapshotId);
        if (bundle.svg() == null || bundle.svg().isBlank()) {
            throw ApiException.unprocessable(ErrorCodes.NO_GRAPH, "当前结果没有关系结构，无法生成图示");
        }
        return ResponseEntity.ok()
                .header("Content-Type", "image/svg+xml;charset=UTF-8")
                .body(bundle.svg());
    }

    private ExportService.ResultBundle currentResult(UUID taskId, UUID snapshotId) {
        var bundle = exports.result(taskId, snapshotId);
        if (!bundle.valid()) throw ApiException.conflict(ErrorCodes.STALE_RESULT, "历史成果仅可在归档中查阅");
        return bundle;
    }

    @PostMapping("/exports")
    public ResponseEntity<ExportService.ExportResult> export(@PathVariable UUID taskId,
            @RequestHeader(value = "Idempotency-Key", required = false) String operationKey,
            @RequestBody ExportRequest request) {
        if (request.snapshotId() == null) {
            throw ApiException.invalid(ErrorCodes.MISSING_SNAPSHOT, "必须指定要导出的快照");
        }
        try {
            return ResponseEntity.status(201).body(exports.export(taskId, request.snapshotId(),
                    request.format(), operationKey == null ? request.operationId() : IdempotencyKey.resolve(operationKey, request.operationId())));
        } catch (ApiException e) {
            failureRecorder.record(taskId, request.snapshotId(), request.format(), e);
            throw e;
        }
    }

    @GetMapping("/exports")
    public List<ExportService.ExportRecordView> records(@PathVariable UUID taskId) {
        return exports.records(taskId);
    }
}
