package com.nju.lawarg.argument.application;

import com.nju.lawarg.argument.domain.IdentityGroup;
import com.nju.lawarg.argument.domain.NormalizedRelations;
import com.nju.lawarg.argument.domain.RelationKind;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** 形式化表达式生成。P 序号仅用于显示，真实引用始终是 segmentId。 */
@Service
public class ExpressionFormatter {

    private static final int MAX_DEPTH = 120;

    public List<String> formatRoots(NormalizedRelations relations, Function<String, String> labelOf,
                                    Function<String, Integer> ordinalOf) {
        if (relations == null) {
            return List.of();
        }
        var byId = relations.byId();
        var aliases = IdentityGroup.representatives(relations, ordinalOf);
        List<String> out = new ArrayList<>();
        for (String root : relations.roots()) {
            out.add(format(root, byId, labelOf, aliases, 0));
        }
        return out;
    }

    private String format(String nodeId, java.util.Map<String, NormalizedRelations.NormalizedNode> byId,
                          Function<String, String> labelOf, IdentityGroup.Representatives aliases, int depth) {
        NormalizedRelations.NormalizedNode node = byId.get(nodeId);
        if (node == null) {
            return "?";
        }
        if (depth > MAX_DEPTH) {
            return "…";
        }
        List<String> parts = new ArrayList<>();
        for (NormalizedRelations.Arg arg : node.args()) {
            if (node.kind() != RelationKind.I) arg = aliases.project(arg);
            if (arg instanceof NormalizedRelations.SegmentArg segment) {
                parts.add(labelOf.apply(segment.segmentId()));
            } else if (arg instanceof NormalizedRelations.NodeArg ref) {
                parts.add(format(ref.nodeId(), byId, labelOf, aliases, depth + 1));
            }
        }
        var ordered = node.kind() == RelationKind.J ? new java.util.LinkedHashSet<>(parts) : parts;
        return node.kind().name() + "(" + String.join(", ", ordered) + ")";
    }
}
