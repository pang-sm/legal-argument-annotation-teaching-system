package com.nju.lawarg.common.port;

import java.util.List;
import java.util.UUID;

/** 由 annotation 模块实现，供任务列表显示真实的提交状态。 */
public interface AnnotationProgressPort {

    record MemberSubmission(UUID userId, String state) {
    }

    record TaskProgress(int annotatorMembers, int submittedCount,
                        boolean allSubmitted, List<MemberSubmission> submissions) {
    }

    TaskProgress progress(UUID taskId);

    String myProposalState(UUID taskId);
}
