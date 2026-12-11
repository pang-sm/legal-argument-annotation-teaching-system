package com.nju.lawarg.common.port;

import java.time.Instant;
import java.util.UUID;

/**
 * 跨模块读取的任务依据投影：任务、文书修订、理由范围与指南版本。
 * 只含只读依据，不含任何标注正文。
 */
public record TaskContext(
        UUID taskId,
        String name,
        String kind,
        String demoState,
        UUID scopeId,
        UUID guideVersionId,
        UUID createdBy,
        UUID activeSegId,
        UUID currentFinalId,
        UUID demoPreparedId,
        UUID publishedDemoId,
        String documentType,
        String documentTitle,
        boolean answerPublic,
        String frozenText,
        int scopeStartCp,
        int scopeEndCp,
        String scopeHash,
        long revision,
        Instant createdAt,
        UUID documentRevisionId) {

    /** 理由范围文本，按码点区间截取。 */
    public String reasonText() {
        return com.nju.lawarg.common.CodePoints.substring(frozenText, scopeStartCp, scopeEndCp);
    }

    public boolean hasUnifiedSegmentation() {
        return activeSegId != null;
    }
}
