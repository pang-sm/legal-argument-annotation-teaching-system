package com.nju.lawarg.annotation.api;

import com.nju.lawarg.annotation.application.AnnotationService;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.IfMatch;
import com.nju.lawarg.common.OperationReceipts;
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
            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch,
            @RequestBody AnnotationService.SaveDraftRequest request) {
        long revision = IfMatch.draftRevision(ifMatch, ifNoneMatch);
        if (revision == 0 && ifNoneMatch == null) {
            throw new ApiException(org.springframework.http.HttpStatus.PRECONDITION_REQUIRED,
                    "INITIAL_DRAFT_PRECONDITION", "首次保存草稿须携带 If-None-Match: *");
        }
        var view = IfMatch.precondition(() -> annotations.saveDraft(taskId, request, revision));
        return ResponseEntity.ok().eTag(String.valueOf(view.revision())).body(view);
    }

    @PostMapping("/submissions")
    public ResponseEntity<Map<String, Object>> submit(@PathVariable UUID taskId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String operationKey,
            @RequestBody SubmitRequest request) {
        long revision = IfMatch.require(ifMatch);
        var operation = OperationReceipts.requireOperation(operationKey);
        if (request.draftRevision() != null || request.operationId() != null) {
            throw ApiException.badRequest("提交条件须通过请求头传递");
        }
        var result = IfMatch.precondition(() -> annotations.submit(taskId, revision, request.segVersionId(), operation));
        return ResponseEntity.ok().eTag(Long.toString(revision)).body(result);
    }

    @GetMapping("/snapshots")
    public java.util.List<SnapshotReadPort.ArchiveEntry> list(@PathVariable UUID taskId) {
        return annotations.listSnapshots(taskId);
    }

    @GetMapping("/snapshots/{snapshotId}")
    public SnapshotReadPort.SnapshotView snapshot(@PathVariable UUID taskId,
                                                  @PathVariable UUID snapshotId) {
        return annotations.getAuthorized(taskId, snapshotId);
    }
}
