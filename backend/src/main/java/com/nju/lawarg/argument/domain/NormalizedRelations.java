package com.nju.lawarg.argument.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 校验并规范化后的关系结构。 */
public record NormalizedRelations(
        List<NormalizedNode> nodes,
        List<String> roots,
        Map<String, String> canonicalByNode) {

    public record NormalizedNode(String nodeId, RelationKind kind, List<Arg> args, String canonicalKey) {
    }

    public sealed interface Arg permits SegmentArg, NodeArg {
    }

    public record SegmentArg(String segmentId) implements Arg {
    }

    public record NodeArg(String nodeId) implements Arg {
    }

    public Map<String, NormalizedNode> byId() {
        Map<String, NormalizedNode> map = new LinkedHashMap<>();
        for (NormalizedNode n : nodes) {
            map.put(n.nodeId(), n);
        }
        return map;
    }

    public static NormalizedRelations empty() {
        return new NormalizedRelations(List.of(), List.of(), Map.of());
    }
}
