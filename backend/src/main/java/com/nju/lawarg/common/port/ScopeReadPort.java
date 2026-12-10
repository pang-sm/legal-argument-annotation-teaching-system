package com.nju.lawarg.common.port;

import java.util.UUID;

/** 裁判理由范围的只读投影，供教学活动读取案例范围。 */
public interface ScopeReadPort {

    record ScopeView(UUID scopeId, UUID documentId, String documentType, String documentTitle,
                     boolean answerPublic, String frozenText, int startCp, int endCp, String scopeHash) {
        public String reasonText() {
            return com.nju.lawarg.common.CodePoints.substring(frozenText, startCp, endCp);
        }
    }

    ScopeView scope(UUID scopeId);

    ScopeView teachingSource(UUID scopeId, UUID teacherId);
}
