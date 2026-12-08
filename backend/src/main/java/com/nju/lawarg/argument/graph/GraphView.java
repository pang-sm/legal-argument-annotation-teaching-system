package com.nju.lawarg.argument.graph;

import java.util.List;

/**
 * 语义结构的视觉投影。节点坐标只是派生布局结果，不作为权威数据回写 AST；
 * sourceMap 保留视觉节点与语义关系/片段的对应，实现图文双向定位。
 */
public record GraphView(
        int width,
        int height,
        boolean layered,
        List<VisualNode> nodes,
        List<VisualEdge> edges) {

    public record VisualNode(
            String id,
            String kind,
            String relation,
            String label,
            double x,
            double y,
            double width,
            double height,
            List<String> relationIds,
            List<String> segmentIds) {
    }

    public record VisualEdge(
            String from,
            String to,
            boolean arrow,
            boolean lateral,
            List<String> relationIds) {
    }

    public static GraphView empty() {
        return new GraphView(320, 120, true, List.of(), List.of());
    }
}
