package com.nju.lawarg.task.application;

import com.nju.lawarg.common.port.TaskMemberPort;
import com.nju.lawarg.task.infrastructure.TaskRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
public class TaskMemberService implements TaskMemberPort {

    private final TaskRepository tasks;

    public TaskMemberService(TaskRepository tasks) {
        this.tasks = tasks;
    }

    @Override
    public List<UUID> activeAnnotatorIds(UUID taskId) {
        return tasks.annotatorIds(taskId);
    }

    @Override
    public UUID activeAdjudicatorId(UUID taskId) {
        return tasks.adjudicatorId(taskId).orElse(null);
    }
}
