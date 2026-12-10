package com.nju.lawarg.task.api;

import com.nju.lawarg.common.IdempotencyKey;
import com.nju.lawarg.common.IfMatch;
import com.nju.lawarg.task.application.TaskService;
import com.nju.lawarg.task.application.TaskView;
import com.nju.lawarg.task.application.TaskViewService;
import com.nju.lawarg.task.domain.AnnotationTask;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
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
@RequestMapping("/api/v1/tasks")
public class TaskController {

    public record CreateTaskRequest(@NotBlank String name, UUID scopeId, UUID guideVersionId,
                                    @NotBlank String kind, List<UUID> annotatorIds, UUID adjudicatorId) {
    }

    public record MembersRequest(List<UUID> annotatorIds, UUID adjudicatorId) {
    }

    public record DemoReviewRequest(boolean approve, String note) {
    }

    private final TaskService tasks;
    private final TaskViewService views;

    public TaskController(TaskService tasks, TaskViewService views) {
        this.tasks = tasks;
        this.views = views;
    }

    @PostMapping
    public ResponseEntity<TaskView> create(@Valid @RequestBody CreateTaskRequest request) {
        AnnotationTask task = tasks.create(request.name(), request.scopeId(), request.guideVersionId(),
                request.kind(), request.annotatorIds(), request.adjudicatorId());
        return ResponseEntity.status(201).body(views.view(task.id()));
    }

    @GetMapping
    public List<TaskView> list() {
        return views.listMine();
    }

    @GetMapping("/{id}")
    public ResponseEntity<TaskView> detail(@PathVariable UUID id) {
        TaskView view = views.view(id);
        return ResponseEntity.ok().eTag(Long.toString(view.revision())).body(view);
    }

    @PatchMapping("/{id}/members")
    public ResponseEntity<Void> changeMembers(@PathVariable UUID id,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String operationKey,
            @RequestBody MembersRequest request) {
        if (ifMatch == null && operationKey == null) {
            tasks.changeMembers(id, request.annotatorIds(), request.adjudicatorId(), null, null);
            return ResponseEntity.noContent().build();
        }
        long revision = IfMatch.require(ifMatch);
        UUID operation = IdempotencyKey.resolve(operationKey, null);
        return IfMatch.precondition(() -> {
            tasks.changeMembers(id, request.annotatorIds(), request.adjudicatorId(), revision, operation);
            return ResponseEntity.noContent().build();
        });
    }

    @PostMapping("/{id}/demo/submit")
    public ResponseEntity<Map<String, Object>> submitDemo(@PathVariable UUID id) {
        tasks.submitDemoForReview(id);
        return ResponseEntity.ok(Map.of("demoState", "IN_REVIEW"));
    }

    @PostMapping("/{id}/demo/review")
    public ResponseEntity<Map<String, Object>> reviewDemo(@PathVariable UUID id,
                                                          @RequestBody DemoReviewRequest request) {
        tasks.reviewDemo(id, request.approve(), request.note());
        return ResponseEntity.ok(Map.of("demoState", request.approve() ? "PUBLISHED" : "REJECTED"));
    }
}
