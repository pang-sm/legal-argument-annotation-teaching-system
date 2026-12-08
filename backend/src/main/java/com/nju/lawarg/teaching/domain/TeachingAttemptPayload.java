package com.nju.lawarg.teaching.domain;

import java.util.List;

/**
 * 试标载荷。片段键是教学活动内固定的计划键（如 S1），与正式标注的 UUID 空间隔离。
 */
public record TeachingAttemptPayload(
        String schemaVersion,
        List<ElementAnswer> elements,
        List<RelationAnswer> relationNodes,
        List<String> roots) {

    public record ElementAnswer(String segmentKey, String labelCode, String propositionText) {
    }

    public record RelationAnswer(String id, String kind, List<Arg> args) {
    }

    public record Arg(String segmentKey, String relationId) {
    }

    public static String currentSchemaVersion() {
        return "1.0";
    }
}
