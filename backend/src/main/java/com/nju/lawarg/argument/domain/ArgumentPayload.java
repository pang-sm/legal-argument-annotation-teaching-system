package com.nju.lawarg.argument.domain;

import java.util.List;

/** 与前端/导出交换的版本化关系载荷。segmentId 为稳定 UUID，P 序号仅用于显示。 */
public record ArgumentPayload(
        String schemaVersion,
        List<ElementInput> elements,
        List<RelationNodeInput> relationNodes,
        List<String> roots) {

    public record ElementInput(String segmentId, String labelCode, String propositionText) {
    }

    public record RelationNodeInput(String id, String kind, List<ArgInput> args) {
    }

    /** 两种引用恰有一种非空。 */
    public record ArgInput(String segmentId, String relationId) {
    }

    public static String currentSchemaVersion() {
        return "1.0";
    }
}
