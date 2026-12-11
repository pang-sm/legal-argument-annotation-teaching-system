package com.nju.lawarg.teaching.api;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.IdempotencyKey;
import com.nju.lawarg.common.IfMatch;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.teaching.application.TeachingService;
import com.nju.lawarg.teaching.domain.TeachingAttemptPayload;
import com.nju.lawarg.teaching.infrastructure.TeachingRepository;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class TeachingController {

    public record CreateActivityRequest(String name, UUID scopeId, UUID guideVersionId,
                                        List<TeachingService.PlanInput> segments,
                                        @com.fasterxml.jackson.annotation.JsonAlias("members") List<UUID> memberIds, UUID demoTaskId,
                                        @com.fasterxml.jackson.annotation.JsonAlias("demoSnapshotId") UUID demoFinalSnapshotId,
                                        UUID standardSegVersionId) {
    }

    public record MembersRequest(List<UUID> add, List<UUID> remove) {
    }

    public record ItemRequest(String itemKey, String dimension, JsonNode expectedValue,
                              String guideSection, Boolean enabled, UUID segmentId) {
    }

    public record AnswerKeyRequest(List<ItemRequest> items, Map<String, String> guideRefs, boolean publish) {
    }

    public record SaveAttemptRequest(TeachingAttemptPayload payload, Long expectedRevision, UUID segVersionId) {
    }

    public record SubmitAttemptRequest(Long revision, UUID operationId, UUID segVersionId) {
    }

    public record NoteRequest(@com.fasterxml.jackson.annotation.JsonAlias("noteKind") String kind,
                              String content, List<String> sourceFeedbackIds) {
    }

    public record NoteRevisionRequest(String content, List<String> sourceFeedbackIds) {
    }

    private final TeachingService teaching;

    public TeachingController(TeachingService teaching) {
        this.teaching = teaching;
    }

    @ModelAttribute
    public void preventCachingPrivateTeachingData(HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
    }

    @PostMapping("/activities")
    public ResponseEntity<TeachingService.ActivityView> create(@RequestBody CreateActivityRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = teaching.create(request.name(), request.scopeId(), request.guideVersionId(), request.segments(),
                request.memberIds(), request.demoTaskId(), request.demoFinalSnapshotId(),
                request.standardSegVersionId(), key);
        return ResponseEntity.status(201).eTag(Long.toString(result.revision())).body(result);
    }

    @GetMapping("/activities")
    public PageView<TeachingService.ActivityView> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return teaching.list(new PageRequest(page, pageSize));
    }

    @GetMapping("/activities/{id}")
    public ResponseEntity<TeachingService.ActivityView> detail(@PathVariable UUID id) {
        var view = teaching.view(id);
        return ResponseEntity.ok().eTag(Long.toString(view.revision())).body(view);
    }

    @GetMapping("/activities/{id}/demo")
    public TeachingService.DemoExample demoExample(@PathVariable UUID id) {
        return teaching.demoExample(id);
    }

    @PostMapping("/activities/{id}/close")
    public ResponseEntity<TeachingService.ActivityView> close(@PathVariable UUID id,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var view = IfMatch.precondition(() -> teaching.close(id, IfMatch.require(ifMatch),
                OperationReceipts.requireOperation(key)));
        return ResponseEntity.ok().eTag(Long.toString(view.revision())).body(view);
    }

    @PatchMapping("/activities/{id}/members")
    public ResponseEntity<TeachingService.ActivityView> members(@PathVariable UUID id, @RequestBody MembersRequest request,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var activity = IfMatch.precondition(() -> teaching.changeMembers(id, request.add(), request.remove(), ifMatch, key));
        return ResponseEntity.ok().eTag(Long.toString(activity.revision())).body(activity);
    }

    @PostMapping("/activities/{id}/answer-keys")
    public ResponseEntity<TeachingService.AnswerKeyView> createAnswerKey(
            @PathVariable UUID id, @RequestBody AnswerKeyRequest request,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        List<TeachingService.AnswerItemInput> items = request.items() == null ? List.of()
                : request.items().stream()
                .map(i -> i == null ? null : new TeachingService.AnswerItemInput(i.itemKey(), i.dimension(),
                        i.expectedValue(), i.guideSection() != null || request.guideRefs() == null
                                ? i.guideSection() : request.guideRefs().get(i.itemKey()), i.enabled(), i.segmentId()))
                .toList();
        var answer = IfMatch.precondition(() -> teaching.createAnswerKey(id, items, request.publish(), ifMatch, key));
        return answerResponse(201, answer);
    }

    @PostMapping("/activities/{id}/answer-keys/{keyId}/publish")
    public ResponseEntity<TeachingService.AnswerKeyView> publish(@PathVariable UUID id, @PathVariable UUID keyId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var answer = IfMatch.precondition(() -> teaching.publishAnswerKey(id, keyId, ifMatch, key));
        return answerResponse(200, answer);
    }

    private ResponseEntity<TeachingService.AnswerKeyView> answerResponse(int status, TeachingService.AnswerKeyView answer) {
        var response = ResponseEntity.status(status);
        if (answer.activityRevision() != null) response.eTag(Long.toString(answer.activityRevision()));
        return response.body(answer);
    }

    @GetMapping("/activities/{id}/answer-keys/current")
    public TeachingService.AnswerKeyView currentAnswerKey(@PathVariable UUID id) {
        return teaching.answerKey(id);
    }

    @GetMapping("/activities/{id}/answer-keys")
    public PageView<TeachingService.AnswerKeyView> answerVersions(@PathVariable UUID id,
            @RequestParam(required = false) Integer versionNo,
            @RequestParam(required = false) String state,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return teaching.answerVersions(id, versionNo, state, new PageRequest(page, pageSize));
    }

    @GetMapping("/activities/{id}/attempts/me")
    public ResponseEntity<TeachingService.AttemptView> getOwnAttempt(@PathVariable UUID id) {
        var view = teaching.getOwnAttempt(id);
        return ResponseEntity.ok().eTag(view.revision()).body(view);
    }

    @PutMapping("/activities/{id}/attempts/me")
    public ResponseEntity<TeachingService.AttemptView> saveAttempt(
            @PathVariable UUID id, @RequestBody SaveAttemptRequest request,
            @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        long revision = revision(ifMatch, request.expectedRevision());
        var view = request.expectedRevision() != null && request.segVersionId() == null
                ? teaching.saveAttempt(id, request.payload(), revision, request.segVersionId(), ifMatch == null)
                : IfMatch.precondition(() -> teaching.saveAttempt(id, request.payload(), revision, request.segVersionId(), ifMatch == null));
        return ResponseEntity.ok().eTag(view.revision()).body(view);
    }

    @PostMapping("/activities/{id}/attempts/submit")
    public Map<String, Object> submitAttempt(@PathVariable UUID id,
                                             @RequestBody SubmitAttemptRequest request,
                                             @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                             @RequestHeader(value = "Idempotency-Key", required = false) String requestKey) {
        long revision = revision(ifMatch, request.revision());
        UUID operationId = request.operationId() == null ? OperationReceipts.requireOperation(requestKey)
                : IdempotencyKey.resolve(requestKey, request.operationId());
        if (request.revision() != null && request.segVersionId() == null) {
            return teaching.submitAttempt(id, revision, operationId, request.segVersionId(), ifMatch == null, requestKey == null);
        }
        return IfMatch.precondition(() -> teaching.submitAttempt(id, revision, operationId, request.segVersionId(),
                ifMatch == null, requestKey == null));
    }

    @PostMapping("/activities/{id}/attempts/me/restart")
    public ResponseEntity<TeachingService.AttemptView> restartAttempt(@PathVariable UUID id,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var view = IfMatch.precondition(() -> teaching.restartAttempt(id, IfMatch.require(ifMatch),
                OperationReceipts.requireOperation(key)));
        return ResponseEntity.status(201).eTag(view.revision()).body(view);
    }

    private long revision(String ifMatch, Long legacyRevision) {
        if (ifMatch == null && legacyRevision != null) {
            return legacyRevision;
        }
        long revision = IfMatch.require(ifMatch);
        if (legacyRevision != null && revision != legacyRevision) {
            throw ApiException.badRequest("If-Match 与请求体的草稿修订号不一致");
        }
        return revision;
    }

    @GetMapping("/training-snapshots/{snapshotId}/feedback")
    public List<TeachingService.FeedbackView> feedback(@PathVariable UUID snapshotId) {
        return teaching.feedback(snapshotId);
    }

    @GetMapping("/training-snapshots/{snapshotId}")
    public TeachingService.AttemptView submittedAttempt(@PathVariable UUID snapshotId) {
        return teaching.submittedAttempt(snapshotId);
    }

    @GetMapping("/activities/{id}/summary")
    public TeachingService.SummaryView summary(@PathVariable UUID id) {
        return teaching.summary(id);
    }

    @PostMapping("/activities/{id}/notes")
    public ResponseEntity<TeachingRepository.NoteRow> addNote(@PathVariable UUID id,
                                                       @RequestBody NoteRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ResponseEntity.status(201).body(teaching.addNote(id, request.kind(), request.content(),
                request.sourceFeedbackIds(), OperationReceipts.requireOperation(key)));
    }

    @GetMapping("/activities/{id}/notes")
    public PageView<TeachingRepository.NoteRow> notes(@PathVariable UUID id,
            @RequestParam(required = false) String noteKind,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return teaching.notes(id, noteKind, new PageRequest(page, pageSize));
    }

    @GetMapping("/activities/{id}/notes/{issueId}/versions")
    public List<TeachingRepository.NoteRow> noteVersions(@PathVariable UUID id, @PathVariable UUID issueId) {
        return teaching.noteVersions(id, issueId);
    }

    @PostMapping("/activities/{id}/notes/{issueId}/versions")
    public ResponseEntity<TeachingRepository.NoteRow> reviseNote(@PathVariable UUID id, @PathVariable UUID issueId,
            @RequestBody NoteRevisionRequest request,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var note = IfMatch.precondition(() -> teaching.reviseNote(id, issueId, IfMatch.require(ifMatch),
                request.content(), request.sourceFeedbackIds(), OperationReceipts.requireOperation(key)));
        return ResponseEntity.status(201).eTag(Integer.toString(note.version())).body(note);
    }
}
