package com.nju.lawarg.argument.application;

import com.nju.lawarg.common.port.SnapshotReadPort;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * 结构化差异识别。只定位差异，不作出裁定结论，也不把边界差异比例当作指南一致率。
 */
@Service
public class DifferenceEngine {

    public record ElementDiff(String segmentId, String labelA, String labelB, String kind) {
    }

    public record RelationDiff(String kind, String nodeA, String nodeB, String expressionA,
                               String expressionB, String detail) {
    }

    public record BoundaryDiff(String kind, int position, String detail) {
    }

    public record Report(boolean sameSegmentation, String segVersionA, String segVersionB,
                         List<BoundaryDiff> boundaryDiffs,
                         List<ElementDiff> elementDiffs,
                         List<RelationDiff> relationDiffs,
                         int totalDifferences) {
    }

    /** 边界比较：对两份提案的终点集合做集合差，仅定位新增/缺失，不代表一致率。 */
    public List<BoundaryDiff> compareBoundaries(List<Integer> endsA, List<Integer> endsB) {
        Set<Integer> a = new TreeSet<>(endsA);
        Set<Integer> b = new TreeSet<>(endsB);
        List<BoundaryDiff> diffs = new ArrayList<>();
        for (int pos : a) {
            if (!b.contains(pos)) {
                diffs.add(new BoundaryDiff("ONLY_A", pos, "仅第一份提案在该位置有边界"));
            }
        }
        for (int pos : b) {
            if (!a.contains(pos)) {
                diffs.add(new BoundaryDiff("ONLY_B", pos, "仅第二份提案在该位置有边界"));
            }
        }
        return diffs;
    }

    public Report compare(SnapshotReadPort.SnapshotView a, SnapshotReadPort.SnapshotView b) {
        return compare(a, b, null, null);
    }

    public Report compare(SnapshotReadPort.SnapshotView a, SnapshotReadPort.SnapshotView b,
                          List<Integer> endsA, List<Integer> endsB) {
        boolean sameSeg = Objects.equals(a.segVersionId(), b.segVersionId());
        List<BoundaryDiff> boundaryDiffs = sameSeg || endsA == null || endsB == null
                ? List.of() : compareBoundaries(endsA, endsB);

        // 不同切割的片段 ID 不可对齐；只能先比较边界，不能制造标签/关系缺失。
        List<ElementDiff> elementDiffs = sameSeg ? compareElements(a, b) : List.of();
        List<RelationDiff> relationDiffs = sameSeg ? compareRelations(a, b) : List.of();
        int total = boundaryDiffs.size() + elementDiffs.size() + relationDiffs.size();
        return new Report(sameSeg, String.valueOf(a.segVersionId()), String.valueOf(b.segVersionId()),
                boundaryDiffs, elementDiffs, relationDiffs, total);
    }

    // ------------------------------------------------------------ 要素

    private List<ElementDiff> compareElements(SnapshotReadPort.SnapshotView a,
                                              SnapshotReadPort.SnapshotView b) {
        Map<String, String> labelsA = new LinkedHashMap<>();
        for (var e : a.elements()) {
            labelsA.put(e.segmentId(), e.labelCode());
        }
        Map<String, String> labelsB = new LinkedHashMap<>();
        for (var e : b.elements()) {
            labelsB.put(e.segmentId(), e.labelCode());
        }
        Set<String> all = new LinkedHashSet<>();
        all.addAll(labelsA.keySet());
        all.addAll(labelsB.keySet());
        List<ElementDiff> diffs = new ArrayList<>();
        for (String seg : all) {
            String la = labelsA.get(seg);
            String lb = labelsB.get(seg);
            if (la == null) {
                diffs.add(new ElementDiff(seg, null, lb, "ONLY_B"));
            } else if (lb == null) {
                diffs.add(new ElementDiff(seg, la, null, "ONLY_A"));
            } else if (!la.equals(lb)) {
                diffs.add(new ElementDiff(seg, la, lb, "DIFFERENT"));
            }
        }
        return diffs;
    }

    // ------------------------------------------------------------ 关系

    private List<RelationDiff> compareRelations(SnapshotReadPort.SnapshotView a,
                                                SnapshotReadPort.SnapshotView b) {
        Map<String, SnapshotReadPort.RelationItem> nodesA = index(a);
        Map<String, SnapshotReadPort.RelationItem> nodesB = index(b);
        Map<String, String> keysA = canonicalKeys(nodesA);
        Map<String, String> keysB = canonicalKeys(nodesB);

        Map<String, String> byKeyA = new LinkedHashMap<>();
        for (var e : keysA.entrySet()) {
            byKeyA.putIfAbsent(e.getValue(), e.getKey());
        }
        Map<String, String> byKeyB = new LinkedHashMap<>();
        for (var e : keysB.entrySet()) {
            byKeyB.putIfAbsent(e.getValue(), e.getKey());
        }

        List<RelationDiff> diffs = new ArrayList<>();
        Set<String> matchedKeys = new HashSet<>();
        for (var entry : byKeyA.entrySet()) {
            if (byKeyB.containsKey(entry.getKey())) {
                matchedKeys.add(entry.getKey());
            }
        }
        for (var entry : byKeyA.entrySet()) {
            if (matchedKeys.contains(entry.getKey())) {
                continue;
            }
            String keyA = entry.getKey();
            String nodeA = entry.getValue();
            Optional<String> directionMatch = byKeyB.keySet().stream()
                    .filter(k -> !matchedKeys.contains(k))
                    .filter(k -> sameKindUnordered(k, keyA))
                    .findFirst();
            if (directionMatch.isPresent()) {
                matchedKeys.add(directionMatch.get());
                diffs.add(new RelationDiff("DIRECTION", nodeA, byKeyB.get(directionMatch.get()),
                        keyA, directionMatch.get(), "关系方向相反或有序参数不同"));
            } else {
                Optional<String> memberMatch = byKeyB.keySet().stream()
                        .filter(k -> !matchedKeys.contains(k))
                        .filter(k -> sameKind(k, keyA))
                        .findFirst();
                if (memberMatch.isPresent()) {
                    matchedKeys.add(memberMatch.get());
                    diffs.add(new RelationDiff("MEMBERS", nodeA, byKeyB.get(memberMatch.get()),
                            keyA, memberMatch.get(), "关系类型相同但参数或嵌套结构不同"));
                } else {
                    diffs.add(new RelationDiff("ONLY_A", nodeA, null, keyA, null,
                            "仅第一份提交包含该关系"));
                }
            }
        }
        for (var entry : byKeyB.entrySet()) {
            if (!matchedKeys.contains(entry.getKey())) {
                diffs.add(new RelationDiff("ONLY_B", null, entry.getValue(), null, entry.getKey(),
                        "仅第二份提交包含该关系"));
            }
        }
        return diffs;
    }

    private static Map<String, SnapshotReadPort.RelationItem> index(SnapshotReadPort.SnapshotView s) {
        Map<String, SnapshotReadPort.RelationItem> map = new LinkedHashMap<>();
        for (var n : s.relationNodes()) {
            map.put(n.nodeId(), n);
        }
        return map;
    }

    private static Map<String, String> canonicalKeys(Map<String, SnapshotReadPort.RelationItem> nodes) {
        Map<String, String> keys = new HashMap<>();
        for (String id : nodes.keySet()) {
            keyOf(id, nodes, keys, new HashSet<>());
        }
        return keys;
    }

    private static String keyOf(String id, Map<String, SnapshotReadPort.RelationItem> nodes,
                                Map<String, String> keys, Set<String> visiting) {
        if (keys.containsKey(id)) {
            return keys.get(id);
        }
        SnapshotReadPort.RelationItem node = nodes.get(id);
        if (node == null || !visiting.add(id)) {
            return "?";
        }
        List<String> parts = new ArrayList<>();
        for (var arg : node.args()) {
            parts.add(arg.relationRef()
                    ? keyOf(arg.segmentOrRelationId(), nodes, keys, visiting)
                    : "P:" + arg.segmentOrRelationId());
        }
        List<String> effective = "J".equals(node.kind()) || "I".equals(node.kind())
                ? new ArrayList<>(new TreeSet<>(parts)) : parts;
        String key = node.kind() + "(" + String.join(",", effective) + ")";
        keys.put(id, key);
        visiting.remove(id);
        return key;
    }

    private static boolean sameKind(String keyA, String keyB) {
        return keyA != null && keyB != null && keyA.substring(0, 1).equals(keyB.substring(0, 1));
    }

    private static boolean sameKindUnordered(String keyA, String keyB) {
        if (!sameKind(keyA, keyB) || keyA.length() < 2 || keyB.length() < 2) {
            return false;
        }
        List<String> a = splitArgs(keyA);
        List<String> b = splitArgs(keyB);
        if (a.size() != b.size()) {
            return false;
        }
        return new TreeSet<>(a).equals(new TreeSet<>(b));
    }

    private static List<String> splitArgs(String key) {
        int open = key.indexOf('(');
        int close = key.lastIndexOf(')');
        if (open < 0 || close <= open + 1) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        int depth = 0;
        StringBuilder cur = new StringBuilder();
        for (char c : key.substring(open + 1, close).toCharArray()) {
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            }
            if (c == ',' && depth == 0) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        if (!cur.isEmpty()) {
            out.add(cur.toString());
        }
        return out;
    }
}
