package com.nju.lawarg.common.port;

import java.util.UUID;

/**
 * 任务行锁。结构变更排他，个人草稿及提交共享锁定切割/指南上下文。
 * 同一账号的个人草稿和提交再通过账号锁串行。
 */
public interface TaskLockPort {

    void lockTask(UUID taskId);

    void lockTaskForAnnotation(UUID taskId);
}
