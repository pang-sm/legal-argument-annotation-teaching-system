package com.nju.lawarg.common.port;

import java.util.List;
import java.util.UUID;

/** 任务在册人员的只读投影，供切割/标注模块统计真实人数。 */
public interface TaskMemberPort {

    List<UUID> activeAnnotatorIds(UUID taskId);

    UUID activeAdjudicatorId(UUID taskId);
}
