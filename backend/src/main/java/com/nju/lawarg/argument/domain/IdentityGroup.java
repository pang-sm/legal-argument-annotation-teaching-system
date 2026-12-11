package com.nju.lawarg.argument.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** 同一组保留原始成员，并以最大序号表示后续命题引用。 */
public record IdentityGroup(String representative, List<String> members, List<String> relationIds) {

    public static List<IdentityGroup> of(Map<String, NormalizedRelations.NormalizedNode> byId,
                                        Function<String, Integer> ordinalOf) {
        Map<String, String> parent = new LinkedHashMap<>();
        Map<String, List<String>> identityMembers = new LinkedHashMap<>();
        for (var relation : byId.values()) {
            if (relation.kind() != RelationKind.I) { continue; }
            List<String> members = new ArrayList<>();
            if (!collectIdentityMembers(relation, byId, members)) { continue; }
            members = members.stream().distinct().toList();
            if (members.size() < 2) { continue; }
            identityMembers.put(relation.nodeId(), members);
            for (String id : members) { parent.putIfAbsent(id, id); }
            String root = identityRoot(members.get(0), parent);
            for (String id : members) { parent.put(identityRoot(id, parent), root); }
        }
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (String id : parent.keySet()) {
            groups.computeIfAbsent(identityRoot(id, parent), ignored -> new ArrayList<>()).add(id);
        }
        List<IdentityGroup> result = new ArrayList<>();
        for (var group : groups.values()) {
            group.sort(Comparator.<String, Integer>comparing(id -> ordinalOf.apply(id),
                    Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(Function.identity()));
            var relations = identityMembers.entrySet().stream()
                    .filter(entry -> group.contains(entry.getValue().getFirst()))
                    .map(Map.Entry::getKey).toList();
            result.add(new IdentityGroup(group.getLast(), List.copyOf(group), relations));
        }
        return result;
    }

    public record Representatives(Map<String, String> segments, Map<String, String> relations) {
        public NormalizedRelations.Arg project(NormalizedRelations.Arg arg) {
            if (arg instanceof NormalizedRelations.SegmentArg segment) {
                return new NormalizedRelations.SegmentArg(segments.getOrDefault(segment.segmentId(), segment.segmentId()));
            }
            if (arg instanceof NormalizedRelations.NodeArg node && relations.containsKey(node.nodeId())) {
                return new NormalizedRelations.SegmentArg(relations.get(node.nodeId()));
            }
            return arg;
        }
    }

    public static Representatives representatives(NormalizedRelations relations, Function<String, Integer> ordinalOf) {
        Map<String, String> segments = new LinkedHashMap<>();
        Map<String, String> identityRelations = new LinkedHashMap<>();
        for (var group : of(relations.byId(), ordinalOf)) {
            group.members().forEach(id -> segments.put(id, group.representative()));
            group.relationIds().forEach(id -> identityRelations.put(id, group.representative()));
        }
        return new Representatives(segments, identityRelations);
    }

    private static String identityRoot(String id, Map<String, String> parent) {
        while (!id.equals(parent.get(id))) { id = parent.get(id); }
        return id;
    }

    private static boolean collectIdentityMembers(NormalizedRelations.NormalizedNode node,
            Map<String, NormalizedRelations.NormalizedNode> byId, List<String> members) {
        for (var arg : node.args()) {
            if (arg instanceof NormalizedRelations.SegmentArg segment) { members.add(segment.segmentId()); }
            else if (arg instanceof NormalizedRelations.NodeArg child) {
                var relation = byId.get(child.nodeId());
                if (relation == null || relation.kind() != RelationKind.I
                        || !collectIdentityMembers(relation, byId, members)) { return false; }
            }
        }
        return true;
    }

}
