package com.nju.lawarg.argument.application;

import com.nju.lawarg.argument.domain.NormalizedRelations;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** 形式化表达式生成。P 序号仅用于显示，真实引用始终是 segmentId。 */
@Service
public class ExpressionFormatter {

    private static final int MAX_DEPTH = 120;

    public List<String> formatRoots(NormalizedRelations relations, Function<String, String> labelOf) {
        if (relations == null) {
            return List.of();
        }
        var byId = relations.byId();
        List<String> out = new ArrayList<>();
        for (String root : relations.roots()) {
            out.add(format(root, byId, labelOf, 0));
        }
        return out;
    }

    private String format(String nodeId, java.util.Map<String, NormalizedRelations.NormalizedNode> byId,
                          Function<String, String> labelOf, int depth) {
        NormalizedRelations.NormalizedNode node = byId.get(nodeId);
        if (node == null) {
            return "?";
        }
        if (depth > MAX_DEPTH) {
            return "…";
        }
        List<String> parts = new ArrayList<>();
        for (NormalizedRelations.Arg arg : node.args()) {
            if (arg instanceof NormalizedRelations.SegmentArg segment) {
                parts.add(labelOf.apply(segment.segmentId()));
            } else if (arg instanceof NormalizedRelations.NodeArg ref) {
                parts.add(format(ref.nodeId(), byId, labelOf, depth + 1));
            }
        }
        return node.kind().name() + "(" + String.join(", ", parts) + ")";
    }
}
