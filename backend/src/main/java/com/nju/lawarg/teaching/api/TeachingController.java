package com.nju.lawarg.teaching.api;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.IdempotencyKey;
import com.nju.lawarg.common.IfMatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.teaching.application.TeachingService;
import com.nju.lawarg.teaching.domain.TeachingAttemptPayload;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class TeachingController {

    public record CreateActivityRequest(String name, UUID scopeId, UUID guideVersionId,
                                        List<TeachingService.PlanInput> segments,
                                        List<UUID> memberIds, UUID demoTaskId,
                                        @com.fasterxml.jackson.annotation.JsonAlias("demoSnapshotId") UUID demoFinalSnapshotId,
                                        UUID standardSegVersionId) {
    }

    public record MembersRequest(List<UUID> add, List<UUID> remove) {
    }

    public record ItemRequest(String itemKey, String dimension, JsonNode expectedValue,
                              String guideSection, Boolean enabled) {
    }

    public record AnswerKeyRequest(List<ItemRequest> items) {
    }

    public record SaveAttemptRequest(TeachingAttemptPayload payload, Long expectedRevision, UUID segVersionId) {
    }

    public record SubmitAttemptRequest(Long revision, UUID operationId, UUID segVersionId) {
    }

    public record NoteRequest(String kind, String content, List<String> sourceFeedbackIds) {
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
    public List<TeachingService.ActivityView> list() {
        return teaching.list();
    }

    @GetMapping("/activities/{id}")
    public TeachingService.ActivityView detail(@PathVariable UUID id) {
        return teaching.view(id);
    }

    @PatchMapping("/activities/{id}/members")
    public ResponseEntity<Void> members(@PathVariable UUID id, @RequestBody MembersRequest request) {
        teaching.changeMembers(id, request.add(), request.remove());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/activities/{id}/answer-keys")
    public ResponseEntity<TeachingService.AnswerKeyView> createAnswerKey(
            @PathVariable UUID id, @RequestBody AnswerKeyRequest request) {
        List<TeachingService.AnswerItemInput> items = request.items() == null ? List.of()
                : request.items().stream()
                .map(i -> new TeachingService.AnswerItemInput(i.itemKey(), i.dimension(),
                        i.expectedValue(), i.guideSection(), i.enabled()))
                .toList();
        return ResponseEntity.status(201).body(teaching.createAnswerKey(id, items));
    }

    @PostMapping("/activities/{id}/answer-keys/{keyId}/publish")
    public TeachingService.AnswerKeyView publish(@PathVariable UUID id, @PathVariable UUID keyId) {
        return teaching.publishAnswerKey(id, keyId);
    }

    @GetMapping("/activities/{id}/answer-keys/current")
    public TeachingService.AnswerKeyView currentAnswerKey(@PathVariable UUID id) {
        return teaching.answerKey(id);
    }

    @GetMapping("/activities/{id}/answer-keys")
    public List<TeachingService.AnswerKeyView> answerVersions(@PathVariable UUID id) {
        return teaching.answerVersions(id);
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
        var view = request.expectedRevision() != null
                ? teaching.saveAttempt(id, request.payload(), revision, request.segVersionId())
                : IfMatch.precondition(() -> teaching.saveAttempt(id, request.payload(), revision, request.segVersionId()));
        return ResponseEntity.ok().eTag(view.revision()).body(view);
    }

    @PostMapping("/activities/{id}/attempts/submit")
    public Map<String, Object> submitAttempt(@PathVariable UUID id,
                                             @RequestBody SubmitAttemptRequest request,
                                             @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                             @RequestHeader(value = "Idempotency-Key", required = false) String requestKey) {
        long revision = revision(ifMatch, request.revision());
        UUID operationId = IdempotencyKey.resolve(requestKey, request.operationId());
        if (request.revision() != null) {
            return teaching.submitAttempt(id, revision, operationId, request.segVersionId());
        }
        return IfMatch.precondition(() -> teaching.submitAttempt(id, revision, operationId, request.segVersionId()));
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

    @GetMapping("/activities/{id}/summary")
    public TeachingService.SummaryView summary(@PathVariable UUID id) {
        return teaching.summary(id);
    }

    @PostMapping("/activities/{id}/notes")
    public ResponseEntity<Map<String, Object>> addNote(@PathVariable UUID id,
                                                       @RequestBody NoteRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ResponseEntity.status(201).body(teaching.addNote(id, request.kind(), request.content(),
                request.sourceFeedbackIds(), IdempotencyKey.resolve(key, null)));
    }

    @GetMapping("/activities/{id}/notes")
    public List<Map<String, Object>> notes(@PathVariable UUID id) {
        return teaching.notes(id);
    }
}
