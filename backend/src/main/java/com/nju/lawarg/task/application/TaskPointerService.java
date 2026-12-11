package com.nju.lawarg.task.application;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.port.TaskLockPort;
import com.nju.lawarg.common.port.TaskPointerPort;
import com.nju.lawarg.task.infrastructure.TaskRepository;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class TaskPointerService implements TaskPointerPort, TaskLockPort {

    private final TaskRepository tasks;

    public TaskPointerService(TaskRepository tasks) {
        this.tasks = tasks;
    }

    @Override
    public void lockTask(UUID taskId) {
        tasks.lock(taskId).orElseThrow(() -> ApiException.notFound("任务不存在"));
    }

    @Override
    public void lockTaskForAnnotation(UUID taskId) {
        tasks.lockShared(taskId).orElseThrow(() -> ApiException.notFound("任务不存在"));
    }

    @Override
    public void setActiveSegmentation(UUID taskId, UUID unifiedSegVersionId) {
        tasks.find(taskId).orElseThrow(() -> ApiException.notFound("任务不存在"));
        tasks.setActiveSegmentation(taskId, unifiedSegVersionId);
    }

    @Override
    public void setFinalSnapshot(UUID taskId, UUID finalSnapshotId) {
        tasks.find(taskId).orElseThrow(() -> ApiException.notFound("任务不存在"));
        tasks.setFinalSnapshot(taskId, finalSnapshotId);
    }

    @Override
    public void setDemoPreparation(UUID taskId, UUID snapshotId, Long preparedRevision) {
        tasks.setDemoPreparation(taskId, snapshotId, preparedRevision);
    }
}
