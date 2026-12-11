package com.nju.lawarg.task.application;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.port.TaskAccess;
import com.nju.lawarg.common.port.TaskAccessPort;
import com.nju.lawarg.common.port.TaskContext;
import com.nju.lawarg.common.port.TaskContextPort;
import com.nju.lawarg.task.domain.AnnotationTask;
import com.nju.lawarg.task.domain.TaskMember;
import com.nju.lawarg.task.infrastructure.DocumentRepository;
import com.nju.lawarg.task.infrastructure.TaskRepository;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** 任务依据与归属的只读取数服务，不依赖任何上级模块，避免端口循环。 */
@Service
public class TaskContextService implements TaskAccessPort, TaskContextPort {

    private final TaskRepository tasks;
    private final DocumentRepository documents;

    public TaskContextService(TaskRepository tasks, DocumentRepository documents) {
        this.tasks = tasks;
        this.documents = documents;
    }

    @Override
    public TaskAccess taskAccess(UUID taskId, UUID userId) {
        AnnotationTask task = tasks.find(taskId).orElse(null);
        if (task == null) {
            return TaskAccess.missing(taskId);
        }
        boolean creator = task.createdBy().equals(userId);
        boolean manager = false;
        boolean annotator = false;
        boolean adjudicator = false;
        boolean active = false;
        for (TaskMember member : tasks.activeMembers(taskId)) {
            if (!member.userId().equals(userId)) {
                continue;
            }
            active = true;
            switch (member.memberKind()) {
                case "MANAGER" -> manager = true;
                case "ANNOTATOR" -> annotator = true;
                case "ADJUDICATOR" -> adjudicator = true;
                default -> {
                }
            }
        }
        return new TaskAccess(taskId, true, creator, manager, annotator, adjudicator, active);
    }

    @Override
    public TaskContext context(UUID taskId) {
        AnnotationTask task = tasks.find(taskId)
                .orElseThrow(() -> ApiException.notFound("任务不存在"));
        DocumentRepository.ScopeContext scope = documents.scopeContext(task.scopeId())
                .orElseThrow(() -> ApiException.notFound("任务的理由范围不存在"));
        return new TaskContext(task.id(), task.name(), task.kind(), task.demoState(), task.scopeId(),
                task.guideVersionId(), task.createdBy(), task.activeSegId(), task.currentFinalId(),
                task.demoPreparedId(), task.publishedDemoId(),
                scope.document().documentType(), scope.document().title(), scope.document().answerPublic(),
                scope.revision().frozenText(), scope.scope().startCp(), scope.scope().endCp(),
                scope.scope().scopeHash(), task.revision(), task.createdAt(), scope.revision().id());
    }

    public AnnotationTask task(UUID taskId) {
        return tasks.find(taskId).orElseThrow(() -> ApiException.notFound("任务不存在"));
    }

    public AnnotationTask lockTask(UUID taskId) {
        return tasks.lock(taskId).orElseThrow(() -> ApiException.notFound("任务不存在"));
    }
}
