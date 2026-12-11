package com.nju.lawarg.adjudication.api;

import com.nju.lawarg.adjudication.application.StructuredMetricService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tasks/{taskId}/structured-metrics")
public class StructuredMetricController {
    private final StructuredMetricService metrics;

    public StructuredMetricController(StructuredMetricService metrics) {
        this.metrics = metrics;
    }

    @GetMapping
    public StructuredMetricService.TaskView list(@PathVariable UUID taskId) {
        return metrics.list(taskId);
    }

    @PostMapping
    public StructuredMetricService.RecordView record(@PathVariable UUID taskId,
                                                       @RequestBody StructuredMetricService.RecordInput input) {
        return metrics.record(taskId, input);
    }
}
