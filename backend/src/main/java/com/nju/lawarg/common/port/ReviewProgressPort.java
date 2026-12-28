package com.nju.lawarg.common.port;

import java.util.UUID;

/** 由 adjudication 模块实现，供任务视图显示未决复核事项。 */
public interface ReviewProgressPort {

    int pendingReviewCount(UUID taskId);

    boolean finalExists(UUID taskId);

    String comparisonRoundState(UUID taskId);
}
