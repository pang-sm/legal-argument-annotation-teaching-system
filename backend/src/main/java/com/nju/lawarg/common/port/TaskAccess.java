package com.nju.lawarg.common.port;

import java.util.UUID;

/**
 * 当前账号对某任务的归属投影。只回答“能否访问、以什么身份访问”，
 * 不携带任何标注正文。
 */
public record TaskAccess(
        UUID taskId,
        boolean exists,
        boolean creator,
        boolean manager,
        boolean annotator,
        boolean adjudicator,
        boolean activeMember) {

    public static TaskAccess missing(UUID taskId) {
        return new TaskAccess(taskId, false, false, false, false, false, false);
    }

    /** 可读取任务元数据与进度。 */
    public boolean canReadTask() {
        return exists && (creator || manager || activeMember);
    }

    /** 可读取本人以外的独立提交（仅指定裁定者）。 */
    public boolean canAdjudicate() {
        return exists && adjudicator;
    }

    public boolean canWriteOwnAnnotation() {
        return exists && annotator && activeMember;
    }
}
