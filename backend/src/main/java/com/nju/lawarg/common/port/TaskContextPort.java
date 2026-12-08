package com.nju.lawarg.common.port;

import java.util.UUID;

/** 由 task 模块实现，供切割、标注、裁定、教学与导出模块读取任务依据。 */
public interface TaskContextPort {

    TaskContext context(UUID taskId);
}
