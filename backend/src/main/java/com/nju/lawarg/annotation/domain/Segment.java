package com.nju.lawarg.annotation.domain;

import java.util.UUID;

/**
 * 片段。偏移相对于裁判理由文本起点，左闭右开。
 * 序号 ordinal 由 startCp 重算，仅用于显示；关系引用始终使用稳定 id。
 */
public record Segment(
        UUID id,
        UUID segVersionId,
        int ordinal,
        int startCp,
        int endCp,
        String quoteText) {
}
