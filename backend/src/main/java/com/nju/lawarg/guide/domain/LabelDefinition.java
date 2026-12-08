package com.nju.lawarg.guide.domain;

import java.util.UUID;

/**
 * 叶标签。labelCode 直接保存实际叶代码（如 GM-L、SM-C、Non-O），
 * 基本类由字典推导，避免 baseType 与 subType 相互矛盾。
 */
public record LabelDefinition(
        UUID id,
        UUID guideVersionId,
        String code,
        String baseType,
        boolean proposition,
        String sectionKey,
        String definition) {
}
