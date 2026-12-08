package com.nju.lawarg.task.api;

import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.task.application.TaskView;
import com.nju.lawarg.task.application.TaskViewService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 已发布的 DEMO 示范任务。DEMO 依据公开标准答案准备并经指定审核人人工审核，
 * 可作为教学内容查看，但不构成正式双人独立标注。
 */
@RestController
@RequestMapping("/api/v1/demo-samples")
public class DemoSampleController {

    private final AuthorizationPolicy auth;
    private final TaskViewService views;

    public DemoSampleController(AuthorizationPolicy auth, TaskViewService views) {
        this.auth = auth;
        this.views = views;
    }

    @GetMapping
    public List<TaskView> list() {
        auth.requireAuthenticated();
        return views.listAllReadable().stream()
                .filter(v -> "DEMO".equals(v.kind()) && "PUBLISHED".equals(v.demoState()))
                .toList();
    }
}
