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
            if (arg instanceof NormalizedRelations.SegmentArg segment) {
                String id = segment.segmentId();
                parts.add(labelOf.apply(node.kind() == RelationKind.I ? id : aliases.segments().getOrDefault(id, id)));
            } else if (arg instanceof NormalizedRelations.NodeArg ref) {
                String representative = node.kind() == RelationKind.I ? null : aliases.relations().get(ref.nodeId());
                parts.add(representative == null ? format(ref.nodeId(), byId, labelOf, aliases, depth + 1)
                        : labelOf.apply(representative));
            }
        }
        return node.kind().name() + "(" + String.join(", ", parts) + ")";
    }
}
