package com.nju.lawarg.common.port;

import java.util.UUID;

/** 由 task 模块实现的任务指针写入，保证活动切割与最终结果属于本任务。 */
public interface TaskPointerPort {

    void setActiveSegmentation(UUID taskId, UUID unifiedSegVersionId);

    void setFinalSnapshot(UUID taskId, UUID finalSnapshotId);

    void setDemoPreparation(UUID taskId, UUID snapshotId, Long preparedRevision);
}
