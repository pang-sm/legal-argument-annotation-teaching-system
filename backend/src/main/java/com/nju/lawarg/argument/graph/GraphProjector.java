package com.nju.lawarg.argument.graph;

import com.nju.lawarg.argument.domain.NormalizedRelations;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * 把已校验的 AST 投影为视觉节点与连线。
 *
 * <p>依据指南 §6：命题为矩形、关系为圆形；S 实心圆、A 空心圆、J/M 带“+”圆、I 为“/”。
 * §6.3.1 M(J(...), pg) 的组合与匹配合并为一个“+”节点；
 * §6.3.4 S(M(ps,pg), pj) 的支持边自被匹配的一般判断节点引出。</p>
 */
@Service
public class GraphProjector {

    public GraphView project(NormalizedRelations relations,
                             Function<String, String> labelOf,
                             Function<String, Integer> ordinalOf) {
        if (relations == null || relations.nodes().isEmpty()) {
            return GraphView.empty();
        }
        Map<String, NormalizedRelations.NormalizedNode> byId = relations.byId();
        Map<String, GraphView.VisualNode> nodes = new LinkedHashMap<>();
        List<MutableEdge> edges = new ArrayList<>();
        Map<String, Integer> edgeIndex = new LinkedHashMap<>();
        java.util.Set<String> visited = new java.util.HashSet<>();

        for (String root : relations.roots()) {
            walk(root, byId, nodes, edges, edgeIndex, visited);
        }
        // 未被根引用但被其他关系引用的子结构也必须出现在图中
        for (String id : byId.keySet()) {
            if (!nodes.containsKey(id) && !isMergedAway(id, byId)) {
                walk(id, byId, nodes, edges, edgeIndex, visited);
            }
        }

        collapseIdentities(byId, nodes, edges, labelOf, ordinalOf);
        GraphView unlaid = new GraphView(0, 0, true,
                new ArrayList<>(nodes.values()),
                edges.stream().map(MutableEdge::toView).toList());
        GraphView laid = new GraphLayout().layout(unlaid);
        List<GraphView.VisualNode> labeled = new ArrayList<>(laid.nodes().size());
        for (GraphView.VisualNode n : laid.nodes()) {
            if ("PROP".equals(n.kind()) && n.label() == null) {
                labeled.add(new GraphView.VisualNode(n.id(), n.kind(), n.relation(),
                        labelOf.apply(n.id()), n.x(), n.y(), n.width(), n.height(),
                        n.relationIds(), n.segmentIds()));
            } else {
                labeled.add(n);
            }
        }
        return new GraphView(laid.width(), laid.height(), laid.layered(), labeled, laid.edges());
    }

    private boolean isMergedAway(String id, Map<String, NormalizedRelations.NormalizedNode> byId) {
        for (var node : byId.values()) {
            if (node.kind() == com.nju.lawarg.argument.domain.RelationKind.M
                    && !node.args().isEmpty()
                    && node.args().get(0) instanceof NormalizedRelations.NodeArg child
                    && id.equals(child.nodeId())) {
                var childNode = byId.get(child.nodeId());
                if (childNode != null
                        && childNode.kind() == com.nju.lawarg.argument.domain.RelationKind.J) {
                    return true;
                }
            }
        }
        return false;
    }

    private void walk(String nodeId, Map<String, NormalizedRelations.NormalizedNode> byId,
                      Map<String, GraphView.VisualNode> nodes,
                      List<MutableEdge> edges, Map<String, Integer> edgeIndex, java.util.Set<String> visited) {
        if (!visited.add(nodeId)) { return; }
        NormalizedRelations.NormalizedNode node = byId.get(nodeId);
        if (node == null) {
            return;
        }
        NormalizedRelations.NormalizedNode mergedJ = mergedJOf(node, byId);
        for (NormalizedRelations.Arg arg : node.args()) {
            if (arg instanceof NormalizedRelations.NodeArg child) {
                walk(child.nodeId(), byId, nodes, edges, edgeIndex, visited);
            } else if (arg instanceof NormalizedRelations.SegmentArg segment) {
                ensureProp(segment.segmentId(), nodeId, nodes);
            }
        }
        String selfId = mergedJ != null ? mergedJ.nodeId() : node.nodeId();
        String renderKind = mergedJ != null
                ? com.nju.lawarg.argument.domain.RelationKind.J.name() : node.kind().name();
        ensureRel(selfId, renderKind, nodeId, nodes);

        if (node.args().isEmpty()) {
            return;
        }
        NormalizedRelations.Arg target = node.args().get(node.args().size() - 1);

        if (mergedJ != null) {
            addEdge(selfId, connector(target, byId, false), true, true, nodeId, edges, edgeIndex);
        } else if (node.kind() == com.nju.lawarg.argument.domain.RelationKind.J
                || node.kind() == com.nju.lawarg.argument.domain.RelationKind.I) {
            // §6.3.2：组合关系连接匹配关系节点本身，而不是其被匹配的一般判断
            for (NormalizedRelations.Arg arg : node.args()) {
                addEdge(connector(arg, byId, true), selfId, false, false, nodeId, edges, edgeIndex);
            }
        } else {
            for (int i = 0; i < node.args().size() - 1; i++) {
                addEdge(connector(node.args().get(i), byId, false), selfId, false, false,
                        nodeId, edges, edgeIndex);
            }
            addEdge(selfId, connector(target, byId, false), true,
                    node.kind() == com.nju.lawarg.argument.domain.RelationKind.M,
                    nodeId, edges, edgeIndex);
        }
    }

    private static NormalizedRelations.NormalizedNode mergedJOf(
            NormalizedRelations.NormalizedNode node,
            Map<String, NormalizedRelations.NormalizedNode> byId) {
        if (node.kind() != com.nju.lawarg.argument.domain.RelationKind.M || node.args().isEmpty()) {
            return null;
        }
        if (node.args().get(0) instanceof NormalizedRelations.NodeArg child) {
            NormalizedRelations.NormalizedNode childNode = byId.get(child.nodeId());
            if (childNode != null
                    && childNode.kind() == com.nju.lawarg.argument.domain.RelationKind.J) {
                return childNode;
            }
        }
        return null;
    }

    /**
     * §6.3.4：作为支持/反对端点时，匹配关系返回被匹配的一般判断；
     * §6.3.2：作为组合/同一成员时，返回匹配关系节点本身。
     */
    private static String connector(NormalizedRelations.Arg arg,
                                    Map<String, NormalizedRelations.NormalizedNode> byId,
                                    boolean asCollectionMember) {
        if (arg instanceof NormalizedRelations.SegmentArg segment) {
            return segment.segmentId();
        }
        NormalizedRelations.NodeArg ref = (NormalizedRelations.NodeArg) arg;
        NormalizedRelations.NormalizedNode node = byId.get(ref.nodeId());
        if (node == null) {
            return ref.nodeId();
        }
        if (!asCollectionMember
                && node.kind() == com.nju.lawarg.argument.domain.RelationKind.M
                && !node.args().isEmpty()) {
            return connector(node.args().get(node.args().size() - 1), byId, false);
        }
        var merged = mergedJOf(node, byId);
        return merged == null ? node.nodeId() : merged.nodeId();
    }

    /** §5.1.5/§6：同一命题共用一个框，以最大序号作后续代表，AST保持原样。 */
    private static void collapseIdentities(Map<String, NormalizedRelations.NormalizedNode> byId,
            Map<String, GraphView.VisualNode> nodes, List<MutableEdge> edges,
            Function<String, String> labelOf, Function<String, Integer> ordinalOf) {
        Map<String, String> parent = new LinkedHashMap<>();
        Map<String, List<String>> identityMembers = new LinkedHashMap<>();
        for (var relation : byId.values()) {
            if (relation.kind() != com.nju.lawarg.argument.domain.RelationKind.I) { continue; }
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
        Map<String, String> aliases = new LinkedHashMap<>();
        for (var group : groups.values()) {
            group.sort(java.util.Comparator.<String>comparingInt(id -> {
                Integer ordinal = ordinalOf.apply(id);
                return ordinal == null ? Integer.MIN_VALUE : ordinal;
            }).thenComparing(Function.identity()));
            String representative = group.get(group.size() - 1);
            java.util.Set<String> owners = new java.util.LinkedHashSet<>();
            for (String member : group) {
                aliases.put(member, representative);
                var original = nodes.remove(member);
                if (original != null) { owners.addAll(original.relationIds()); }
            }
            for (var identity : identityMembers.entrySet()) {
                if (group.contains(identity.getValue().get(0))) {
                    aliases.put(identity.getKey(), representative);
                    owners.add(identity.getKey());
                    nodes.remove(identity.getKey());
                }
            }
            String label = group.stream().map(labelOf).collect(java.util.stream.Collectors.joining("/"));
            nodes.put(representative, new GraphView.VisualNode(representative, "PROP", null, label,
                    0, 0, 0, 0, List.copyOf(owners), List.copyOf(group)));
        }
        List<MutableEdge> remapped = new ArrayList<>();
        Map<String, Integer> index = new LinkedHashMap<>();
        for (var edge : edges) {
            for (String owner : edge.relationIds) {
                addEdge(aliases.getOrDefault(edge.from, edge.from), aliases.getOrDefault(edge.to, edge.to),
                        edge.arrow, edge.lateral, owner, remapped, index);
            }
        }
        edges.clear();
        edges.addAll(remapped);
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
                if (relation == null || relation.kind() != com.nju.lawarg.argument.domain.RelationKind.I
                        || !collectIdentityMembers(relation, byId, members)) { return false; }
            }
        }
        return true;
    }

    private static void ensureProp(String segmentId, String owner,
                                   Map<String, GraphView.VisualNode> nodes) {
        GraphView.VisualNode existing = nodes.get(segmentId);
        if (existing == null) {
            nodes.put(segmentId, new GraphView.VisualNode(segmentId, "PROP", null, null,
                    0, 0, 0, 0, List.of(owner), List.of(segmentId)));
        } else {
            nodes.put(segmentId, withRelation(existing, owner));
        }
    }

    private static void ensureRel(String nodeId, String kind, String owner,
                                  Map<String, GraphView.VisualNode> nodes) {
        GraphView.VisualNode existing = nodes.get(nodeId);
        if (existing == null) {
            nodes.put(nodeId, new GraphView.VisualNode(nodeId, "REL", kind, null,
                    0, 0, 0, 0, List.of(owner), List.of()));
        } else {
            nodes.put(nodeId, withRelation(existing, owner));
        }
    }

    private static GraphView.VisualNode withRelation(GraphView.VisualNode node, String owner) {
        if (node.relationIds().contains(owner)) {
            return node;
        }
        List<String> rels = new ArrayList<>(node.relationIds());
        rels.add(owner);
        return new GraphView.VisualNode(node.id(), node.kind(), node.relation(), node.label(),
                node.x(), node.y(), node.width(), node.height(), rels, node.segmentIds());
    }

    private static void addEdge(String from, String to, boolean arrow, boolean lateral, String owner,
                                List<MutableEdge> edges, Map<String, Integer> index) {
        if (from == null || to == null || from.equals(to)) {
            return;
        }
        String key = from + ">" + to + ">" + (arrow ? 1 : 0);
        Integer existing = index.get(key);
        if (existing != null) {
            if (!edges.get(existing).relationIds.contains(owner)) { edges.get(existing).relationIds.add(owner); }
            return;
        }
        index.put(key, edges.size());
        edges.add(new MutableEdge(from, to, arrow, lateral, new ArrayList<>(List.of(owner))));
    }

    private static final class MutableEdge {
        final String from;
        final String to;
        final boolean arrow;
        final boolean lateral;
        final List<String> relationIds;

        MutableEdge(String from, String to, boolean arrow, boolean lateral, List<String> relationIds) {
            this.from = from;
            this.to = to;
            this.arrow = arrow;
            this.lateral = lateral;
            this.relationIds = relationIds;
        }

        GraphView.VisualEdge toView() {
            return new GraphView.VisualEdge(from, to, arrow, lateral, List.copyOf(relationIds));
        }
    }
}
