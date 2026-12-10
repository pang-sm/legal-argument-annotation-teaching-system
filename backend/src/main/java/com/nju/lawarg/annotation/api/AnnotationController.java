package com.nju.lawarg.annotation.api;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.annotation.application.AnnotationService;
import com.nju.lawarg.common.IfMatch;
import com.nju.lawarg.common.port.SnapshotReadPort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tasks/{taskId}")
public class AnnotationController {

    public record SubmitRequest(Long draftRevision, UUID segVersionId, UUID operationId) {
    }

    private final AnnotationService annotations;

    public AnnotationController(AnnotationService annotations) {
        this.annotations = annotations;
    }

    @GetMapping("/drafts/me")
    public ResponseEntity<AnnotationService.DraftView> getOwn(@PathVariable UUID taskId) {
        var view = annotations.getOwnDraft(taskId);
        return ResponseEntity.ok().eTag(String.valueOf(view.revision())).body(view);
    }

    @PutMapping("/drafts/me")
    public ResponseEntity<AnnotationService.DraftView> save(
            @PathVariable UUID taskId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestBody AnnotationService.SaveDraftRequest request) {
        long revision = IfMatch.parse(ifMatch);
        var view = annotations.saveDraft(taskId, request, revision);
        return ResponseEntity.ok().eTag(String.valueOf(view.revision())).body(view);
    }

    @PostMapping("/submissions")
    public Map<String, Object> submit(@PathVariable UUID taskId, @RequestBody SubmitRequest request) {
        if (request.operationId() == null) {
            throw com.nju.lawarg.common.ApiException.invalid(ErrorCodes.MISSING_OPERATION_ID,
                    "提交必须携带 operationId");
        }
        return annotations.submit(taskId, request.draftRevision() == null ? 0 : request.draftRevision(),
                request.segVersionId(), request.operationId());
    }

    @GetMapping("/snapshots")
    public java.util.List<AnnotationService.SnapshotSummary> list(@PathVariable UUID taskId) {
        return annotations.listSnapshots(taskId);
    }

    @GetMapping("/snapshots/{snapshotId}")
    public SnapshotReadPort.SnapshotView snapshot(@PathVariable UUID taskId,
                                                  @PathVariable UUID snapshotId) {
        return annotations.getAuthorized(taskId, snapshotId);
    }
}
