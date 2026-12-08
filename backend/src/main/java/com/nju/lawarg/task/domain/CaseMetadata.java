package com.nju.lawarg.task.domain;

/**
 * 三类文书共用的案件信息录入视图。写入时按文书类别落到对应子表，
 * 未提供的字段保留 NULL 并显示为缺失，不推测补全。
 */
public record CaseMetadata(
        // 普通裁判文书
        String caseNo,
        String courtName,
        String courtLevel,
        String trialLevel,
        String judgmentDate,
        String caseNature,
        String causeOfAction,
        String resultType,
        // 指导性案例 / 参考案例
        String caseName,
        String publicationDate,
        String caseType,
        String relatedArticles,
        String keyPoints,
        String repositoryNo,
        String holdingSummary) {

    public static CaseMetadata empty() {
        return new CaseMetadata(null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }
}
