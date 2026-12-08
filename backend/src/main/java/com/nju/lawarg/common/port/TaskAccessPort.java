package com.nju.lawarg.common.port;

import java.util.UUID;

/** 由 task 模块实现，供身份授权判断与导出权限核对使用。 */
public interface TaskAccessPort {

    TaskAccess taskAccess(UUID taskId, UUID userId);
}
