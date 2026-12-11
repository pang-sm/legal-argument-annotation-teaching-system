package com.nju.lawarg.argument.application;

import com.nju.lawarg.argument.domain.ArgumentPayload;
import com.nju.lawarg.argument.domain.IdentityGroup;
import com.nju.lawarg.argument.domain.NormalizedRelations;
import com.nju.lawarg.argument.domain.NormalizedRelations.Arg;
import com.nju.lawarg.argument.domain.NormalizedRelations.NodeArg;
import com.nju.lawarg.argument.domain.NormalizedRelations.NormalizedNode;
import com.nju.lawarg.argument.domain.NormalizedRelations.SegmentArg;
import com.nju.lawarg.argument.domain.RelationKind;
import com.nju.lawarg.common.port.SnapshotReadPort.SnapshotView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;

/** 冻结的原始引用和按同一组代表计算的当前比较键。 */
public record RelationKeys(Map<String, String> original, Map<String, String> comparison) {

    public static RelationKeys of(SnapshotView snapshot) {
        Map<String, Integer> ordinals = new HashMap<>();
        // SnapshotReadPort 返回的是固定切割顺序，持久化约束确保每个片段唯一。
        for (var element : snapshot.elements()) {
            ordinals.put(element.segmentId(), ordinals.size());
        }
        var nodes = snapshot.relationNodes().stream().map(node ->
                new NormalizedNode(node.nodeId(), RelationKind.valueOf(node.kind()),
                        node.args().stream().<Arg>map(arg -> arg.relationRef()
                                ? new NodeArg(arg.segmentOrRelationId())
                                : new SegmentArg(arg.segmentOrRelationId())).toList(), null)).toList();
        return of(new NormalizedRelations(nodes, snapshot.roots(), Map.of()), ordinals::get);
    }

    public static RelationKeys of(Iterable<ArgumentPayload.RelationNodeInput> input,
                                  Function<String, Integer> ordinalOf) {
        List<NormalizedNode> nodes = new ArrayList<>();
        for (var node : input) {
            nodes.add(new NormalizedNode(node.id(), RelationKind.valueOf(node.kind()),
                    node.args().stream().<Arg>map(arg -> arg.segmentId() == null
                            ? new NodeArg(arg.relationId()) : new SegmentArg(arg.segmentId())).toList(), null));
        }
        return of(new NormalizedRelations(nodes, List.of(), Map.of()), ordinalOf);
    }

    public static RelationKeys of(NormalizedRelations relations, Function<String, Integer> ordinalOf) {
        var nodes = relations.byId();
        var aliases = IdentityGroup.representatives(relations, ordinalOf);
        Map<String, String> originals = new LinkedHashMap<>();
        Map<String, String> comparison = new LinkedHashMap<>();
        for (String id : nodes.keySet()) {
            keyOf(id, nodes, originals, null);
            keyOf(id, nodes, comparison, aliases);
        }
        return new RelationKeys(originals, comparison);
    }

    private static String keyOf(String id, Map<String, NormalizedNode> nodes, Map<String, String> memo,
                                IdentityGroup.Representatives aliases) {
        String cached = memo.get(id);
        if (cached != null) return cached;
        var node = nodes.get(id);
        if (node == null) return "?";

        List<String> parts = new ArrayList<>();
        for (Arg arg : node.args()) {
            if (aliases != null && node.kind() != RelationKind.I) {
                arg = aliases.project(arg);
            }
            if (arg instanceof SegmentArg segment) {
                parts.add("P:" + segment.segmentId());
            } else if (arg instanceof NodeArg child) {
                parts.add(keyOf(child.nodeId(), nodes, memo, aliases));
            }
        }
        var ordered = node.kind().ordered() ? parts : new TreeSet<>(parts);
        String key = node.kind().name() + "(" + String.join(",", ordered) + ")";
        memo.put(id, key);
        return key;
    }
}
