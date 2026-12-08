package com.nju.lawarg.argument.domain;

import java.util.List;

/**
 * 论证表达式。叶为命题引用，内部节点为 S/A/J/M/I 关系。
 * 语义结构是无递归引用环的表达式图，不是单棵二叉树：
 * 同一子关系可同时被根列表和攻击关系引用。
 */
public sealed interface ArgumentExpr permits ArgumentExpr.PropositionRef, ArgumentExpr.RelationExpr {

    record PropositionRef(String segmentId) implements ArgumentExpr {
    }

    record RelationExpr(String nodeId, RelationKind kind, List<ArgumentExpr> args) implements ArgumentExpr {

        public RelationExpr {
            args = List.copyOf(args);
        }
    }

    /** 按显示序号渲染为形式化表达式，例如 A(P3, S(P1, P2))。 */
    static String format(ArgumentExpr expr, java.util.function.Function<String, String> labelOf) {
        if (expr instanceof PropositionRef p) {
            return labelOf.apply(p.segmentId());
        }
        RelationExpr r = (RelationExpr) expr;
        StringBuilder sb = new StringBuilder(r.kind().name()).append('(');
        for (int i = 0; i < r.args().size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(format(r.args().get(i), labelOf));
        }
        return sb.append(')').toString();
    }
}
