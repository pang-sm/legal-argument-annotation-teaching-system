package com.nju.lawarg.task.api;

import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.common.IfMatch;
import com.nju.lawarg.task.application.TaskService;
import com.nju.lawarg.task.application.TaskView;
import com.nju.lawarg.task.application.TaskViewService;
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
import org.springframework.web.bind.annotation.RequestParam;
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

    public record DemoPublicationRequest(UUID segVersionId, boolean graphConfirmed, String reviewNote) {
    }

    private final TaskService tasks;
    private final TaskViewService views;

    public TaskController(TaskService tasks, TaskViewService views) {
        this.tasks = tasks;
        this.views = views;
    }

    @PostMapping
    public ResponseEntity<TaskView> create(@Valid @RequestBody CreateTaskRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        TaskView view = tasks.create(request.name(), request.scopeId(), request.guideVersionId(),
                request.kind(), request.annotatorIds(), request.adjudicatorId(), OperationReceipts.requireOperation(key));
        return ResponseEntity.status(201).eTag(Long.toString(view.revision())).body(view);
    }

    @GetMapping
    public PageView<TaskView> list(@RequestParam(required = false) String kind,
            @RequestParam(required = false) String stage,
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "false") boolean pending,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        return views.listMine(kind, stage, keyword, pending, new PageRequest(page, pageSize));
    }

    @GetMapping("/{id}")
    public ResponseEntity<TaskView> detail(@PathVariable UUID id) {
        TaskView view = views.view(id);
        return ResponseEntity.ok().eTag(Long.toString(view.revision())).body(view);
    }

    @PatchMapping("/{id}/members")
    public ResponseEntity<TaskView> changeMembers(@PathVariable UUID id,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String operationKey,
            @RequestBody MembersRequest request) {
        long revision = IfMatch.require(ifMatch);
        UUID operation = OperationReceipts.requireOperation(operationKey);
        return IfMatch.precondition(() -> {
            var view = tasks.changeMembers(id, request.annotatorIds(), request.adjudicatorId(), revision, operation);
            return view == null ? ResponseEntity.noContent().build()
                    : ResponseEntity.ok().eTag(Long.toString(view.revision())).body(view);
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

    @PostMapping("/{id}/demo-publications")
    public TaskService.DemoPublication publishDemo(@PathVariable UUID id, @RequestBody DemoPublicationRequest request,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return IfMatch.precondition(() -> tasks.publishDemo(id, request.segVersionId(), request.graphConfirmed(),
                request.reviewNote(), IfMatch.require(ifMatch), OperationReceipts.requireOperation(key)));
    }
}
