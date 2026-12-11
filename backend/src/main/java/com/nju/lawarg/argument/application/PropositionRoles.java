package com.nju.lawarg.argument.application;

import com.nju.lawarg.argument.domain.IdentityGroup;
import com.nju.lawarg.argument.domain.NormalizedRelations;
import com.nju.lawarg.argument.domain.RelationKind;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** 从已保存的支持结构推导角色，组合及匹配单元可以共同构成支持依据。 */
public final class PropositionRoles {
    private PropositionRoles() {
    }

    public static Map<String, String> derive(NormalizedRelations relations, Function<String, Integer> ordinalOf) {
        var nodes = relations.byId();
        var aliases = IdentityGroup.representatives(relations, ordinalOf);
        Set<String> premises = new HashSet<>();
        Set<String> conclusions = new HashSet<>();
        Set<String> visited = new HashSet<>();
        for (String root : relations.roots()) {
            collectSupport(root, nodes, aliases.relations(), visited, premises, conclusions);
        }
        Map<String, String> roles = new LinkedHashMap<>();
        conclusions.forEach(id -> roles.put(aliases.segments().getOrDefault(id, id), "CONCLUSION"));
        premises.forEach(id -> roles.compute(aliases.segments().getOrDefault(id, id),
                (key, role) -> role == null || "PREMISE".equals(role) ? "PREMISE" : "INTERMEDIATE_CONCLUSION"));
        return roles;
    }

    private static void collectSupport(String id, Map<String, NormalizedRelations.NormalizedNode> nodes,
                                       Map<String, String> identityRelations, Set<String> visited,
                                       Set<String> premises, Set<String> conclusions) {
        var node = nodes.get(id);
        if (node == null || !visited.add(id)) return;
        if (node.kind() == RelationKind.S && node.args().size() == 2) {
            collectPremises(node.args().getFirst(), nodes, new HashSet<>(), premises);
            var target = node.args().getLast();
            if (target instanceof NormalizedRelations.SegmentArg segment) {
                conclusions.add(segment.segmentId());
            } else if (target instanceof NormalizedRelations.NodeArg relation
                    && identityRelations.containsKey(relation.nodeId())) {
                conclusions.add(identityRelations.get(relation.nodeId()));
            }
        }
        for (var arg : node.args()) {
            if (arg instanceof NormalizedRelations.NodeArg child) {
                collectSupport(child.nodeId(), nodes, identityRelations, visited, premises, conclusions);
            }
        }
    }

    private static void collectPremises(NormalizedRelations.Arg arg,
                                        Map<String, NormalizedRelations.NormalizedNode> nodes,
                                        Set<String> visited, Set<String> premises) {
        if (arg instanceof NormalizedRelations.SegmentArg segment) {
            premises.add(segment.segmentId());
            return;
        }
        var child = nodes.get(((NormalizedRelations.NodeArg) arg).nodeId());
        if (child == null || !visited.add(child.nodeId())) return;
        switch (child.kind()) {
            case S -> {
                if (child.args().size() == 2) collectPremises(child.args().getLast(), nodes, visited, premises);
            }
            case J, M, I -> child.args().forEach(member -> collectPremises(member, nodes, visited, premises));
            case A -> { }
        }
    }
}
