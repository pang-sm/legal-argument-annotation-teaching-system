package com.nju.lawarg.annotation.api;

import com.nju.lawarg.annotation.application.AnnotationService;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.IfMatch;
import com.nju.lawarg.common.IdempotencyKey;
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
        if (ifNoneMatch != null && (!"*".equals(ifNoneMatch) || ifMatch != null)) {
            throw ApiException.badRequest("新建草稿应单独使用 If-None-Match: *");
        }
        long revision = ifNoneMatch == null ? IfMatch.require(ifMatch) : 0;
        var view = IfMatch.precondition(() -> annotations.saveDraft(taskId, request, revision));
        return ResponseEntity.ok().eTag(String.valueOf(view.revision())).body(view);
    }

    @PostMapping("/submissions")
    public Map<String, Object> submit(@PathVariable UUID taskId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String operationKey,
            @RequestBody SubmitRequest request) {
        if (ifMatch == null && operationKey == null && request.draftRevision() != null) {
            return annotations.submit(taskId, request.draftRevision(), request.segVersionId(),
                    IdempotencyKey.resolve(null, request.operationId()));
        }
        long revision = IfMatch.require(ifMatch);
        if (request.draftRevision() != null && request.draftRevision() != revision) {
            throw ApiException.badRequest("If-Match 与 draftRevision 不一致");
        }
        UUID operationId = IdempotencyKey.resolve(operationKey, request.operationId());
        return IfMatch.precondition(() -> annotations.submit(taskId, revision, request.segVersionId(), operationId));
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
