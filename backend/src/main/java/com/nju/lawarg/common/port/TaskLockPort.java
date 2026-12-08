package com.nju.lawarg.common.port;

import java.util.UUID;

/**
 * 任务行锁。所有结构写操作（切割、草稿、提交、裁定、最终确认）先锁 task 行，
 * 避免“校验通过后依据被替换”的竞态；每个命令只修改一个任务。
 */
public interface TaskLockPort {

    void lockTask(UUID taskId);
}
