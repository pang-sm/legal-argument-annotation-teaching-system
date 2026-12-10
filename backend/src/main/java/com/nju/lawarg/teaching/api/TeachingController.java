package com.nju.lawarg.teaching.api;

import com.nju.lawarg.common.ErrorCodes;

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
                                        List<UUID> memberIds) {
    }

    public record MembersRequest(List<UUID> add, List<UUID> remove) {
    }

    public record ItemRequest(String itemKey, String dimension, JsonNode expectedValue,
                              String guideSection, Boolean enabled) {
    }

    public record AnswerKeyRequest(List<ItemRequest> items) {
    }

    public record SaveAttemptRequest(TeachingAttemptPayload payload, Long expectedRevision) {
    }

    public record SubmitAttemptRequest(Long revision, UUID operationId) {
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
    public ResponseEntity<TeachingService.ActivityView> create(@RequestBody CreateActivityRequest request) {
        return ResponseEntity.status(201).body(teaching.create(request.name(), request.scopeId(),
                request.guideVersionId(), request.segments(), request.memberIds()));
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

    @GetMapping("/activities/{id}/attempts/me")
    public TeachingService.AttemptView getOwnAttempt(@PathVariable UUID id) {
        return teaching.getOwnAttempt(id);
    }

    @PutMapping("/activities/{id}/attempts/me")
    public ResponseEntity<TeachingService.AttemptView> saveAttempt(
            @PathVariable UUID id, @RequestBody SaveAttemptRequest request) {
        var view = teaching.saveAttempt(id, request.payload(),
                request.expectedRevision() == null ? 0 : request.expectedRevision());
        return ResponseEntity.ok().eTag(view.revision()).body(view);
    }

    @PostMapping("/activities/{id}/attempts/submit")
    public Map<String, Object> submitAttempt(@PathVariable UUID id,
                                             @RequestBody SubmitAttemptRequest request) {
        if (request.operationId() == null) {
            throw com.nju.lawarg.common.ApiException.invalid(ErrorCodes.MISSING_OPERATION_ID,
                    "提交必须携带 operationId");
        }
        return teaching.submitAttempt(id, request.revision() == null ? 0 : request.revision(),
                request.operationId());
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
                                                       @RequestBody NoteRequest request) {
        return ResponseEntity.status(201).body(teaching.addNote(id, request.kind(), request.content(),
                request.sourceFeedbackIds()));
    }

    @GetMapping("/activities/{id}/notes")
    public List<Map<String, Object>> notes(@PathVariable UUID id) {
        return teaching.notes(id);
    }
}
