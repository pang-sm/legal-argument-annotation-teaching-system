package com.nju.lawarg.argument.application;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.argument.domain.ArgumentPayload;
import com.nju.lawarg.argument.domain.NormalizedRelations;
import com.nju.lawarg.argument.domain.RelationKind;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * 关系结构校验。只执行明确的结构规则：
 * 引用存在、归属同一切割、参数数量、重复、自引用、表达式引用环。
 * “通常”“理论上”等语义倾向只输出警告，不擅自升级为绝对业务规则。
 */
@Service
public class RelationValidator {

    private final int maxNodes;
    private final int maxDepth;
    // A compact shared DAG may have exponentially large expanded expressions.
    private static final long MAX_EXPRESSION_CHARS = 1_000_000;
    private static final long MAX_TOTAL_EXPRESSION_CHARS = 8_000_000;
    private static final class DepthLimitException extends RuntimeException { }
    private static final class ExpansionLimitException extends RuntimeException { }

    public RelationValidator(@Value("${lawarg.relations.max-nodes:2000}") int maxNodes,
                             @Value("${lawarg.relations.max-depth:120}") int maxDepth) {
        this.maxNodes = maxNodes;
        this.maxDepth = maxDepth;
    }

    /**
     * @param payload           关系载荷
     * @param guide             固定指南版本
     * @param labelsBySegment   片段 ID → 叶标签（可为空字符串或缺失）
     * @param requireReferences 是否要求引用片段存在且已标注（提交/统一时）
     */
    public ValidationResult validate(ArgumentPayload payload, GuideRuleSet guide,
                                     Map<String, String> labelsBySegment,
                                     boolean requireReferences) {
        return validate(payload, guide, labelsBySegment, requireReferences, requireReferences);
    }

    /**
     * @param requireReferences 引用片段必须属于当前统一切割
     * @param requireLabels     被引用片段必须已标注为命题（提交时）
     */
    public ValidationResult validate(ArgumentPayload payload, GuideRuleSet guide,
                                     Map<String, String> labelsBySegment,
                                     boolean requireReferences, boolean requireLabels) {
        ValidationResult.Builder b = ValidationResult.builder();
        if (payload == null) {
            return b.build(NormalizedRelations.empty());
        }
        String schema = payload.schemaVersion();
        if (schema != null && !schema.isBlank() && !ArgumentPayload.currentSchemaVersion().equals(schema)) {
            b.error(ErrorCodes.UNSUPPORTED_SCHEMA, "不支持的关系结构版本: " + schema, "schemaVersion", null, null);
            return b.build(NormalizedRelations.empty());
        }
        List<ArgumentPayload.RelationNodeInput> rawNodes = payload.relationNodes() == null
                ? List.of() : payload.relationNodes();
        if (rawNodes.size() > maxNodes) {
            b.error(ErrorCodes.RELATION_TOO_LARGE, "关系节点数量超过实现限额 " + maxNodes, "relationNodes", null, null);
            return b.build(NormalizedRelations.empty());
        }
        if (rawNodes.isEmpty()) {
            if (payload.roots() != null && !payload.roots().isEmpty()) {
                b.error(ErrorCodes.ROOTS_WITHOUT_NODES, "存在根关系但没有关系节点", "roots", null, "§4.2");
            }
            return b.build(NormalizedRelations.empty());
        }

        Map<String, ArgumentPayload.RelationNodeInput> nodeById = new LinkedHashMap<>();
        // 快照按 UUID 存储，同一 UUID 的大小写写法不能标识两个节点。
        Set<String> seenNodeIds = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (ArgumentPayload.RelationNodeInput n : rawNodes) {
            if (n == null || n.id() == null || n.id().isBlank()) {
                b.error(ErrorCodes.MISSING_NODE_ID, "关系节点缺少 id", "relationNodes", null, null);
                continue;
            }
            nodeById.put(n.id(), n);
            if (!seenNodeIds.add(n.id())) {
                b.error(ErrorCodes.DUPLICATE_NODE_ID, "关系节点 id 重复: " + n.id(),
                        "relationNodes." + n.id(), n.id(), null);
            }
            if (!isUuid(n.id())) {
                b.error(ErrorCodes.INVALID_NODE_ID, "关系节点 id 必须是 UUID: " + n.id(),
                        "relationNodes." + n.id(), n.id(), null);
            }
        }

        validateArguments(nodeById, guide, labelsBySegment, requireReferences, requireLabels, b);

        Map<String, List<String>> refGraph = new HashMap<>();
        for (ArgumentPayload.RelationNodeInput n : nodeById.values()) {
            if (n.args() == null) {
                continue;
            }
            for (ArgumentPayload.ArgInput a : n.args()) {
                if (a != null && a.relationId() != null && nodeById.containsKey(a.relationId())) {
                    refGraph.computeIfAbsent(n.id(), k -> new ArrayList<>()).add(a.relationId());
                }
            }
        }
        Map<String, String> canonical = new HashMap<>();
        Map<String, Integer> depths = new HashMap<>();
        try {
            List<String> cycle = findCycle(refGraph);
            if (cycle != null) {
                b.error(ErrorCodes.RELATION_REFERENCE_CYCLE,
                        "关系引用构成环，表达式无法有限展开: " + String.join(" → ", cycle),
                        "relationNodes", cycle.get(0), "§5.3.6");
                return b.build(NormalizedRelations.empty());
            }
            for (String id : nodeById.keySet()) {
                computeKey(id, nodeById, canonical, depths, new HashSet<>());
            }
        } catch (DepthLimitException e) {
            b.error(ErrorCodes.RELATION_DEPTH_EXCEEDED, "关系嵌套深度超过实现限额 " + maxDepth,
                    "relationNodes", null, "§5.3.6");
            return b.build(NormalizedRelations.empty());
        } catch (ExpansionLimitException e) {
            b.error(ErrorCodes.RELATION_TOO_LARGE, "共享子结构展开后的表达式超过实现资源限额，请拆分提交结构",
                    "relationNodes", null, "§5.3.6");
            return b.build(NormalizedRelations.empty());
        }
        int tooDeep = depths.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        if (tooDeep > maxDepth) {
            b.error(ErrorCodes.RELATION_DEPTH_EXCEEDED, "关系嵌套深度超过实现限额 " + maxDepth,
                    "relationNodes", null, "§5.3.6");
            return b.build(NormalizedRelations.empty());
        }

        validateDistinctMembers(nodeById, canonical, b);
        List<String> roots = payload.roots() == null ? List.of() : payload.roots();
        Set<String> seenRoots = new LinkedHashSet<>();
        for (String root : roots) {
            if (root == null || !nodeById.containsKey(root)) {
                b.error(ErrorCodes.UNKNOWN_ROOT, "根关系不存在: " + root, "roots", root, "§4.2");
            } else if (!seenRoots.add(root)) {
                b.warn(ErrorCodes.DUPLICATE_ROOT, "根关系重复列出: " + root, "roots", root, "§4.2");
            }
        }
        Map<String, String> keyToRoot = new HashMap<>();
        for (String root : seenRoots) {
            String key = canonical.get(root);
            if (key == null) {
                continue;
            }
            String previous = keyToRoot.put(key, root);
            if (previous != null) {
                b.error(ErrorCodes.DUPLICATE_CANONICAL, "根关系 " + previous + " 与 " + root + " 结构相同，不能重复建立有效关系",
                        "roots", root, "§4.2");
            }
        }
        semanticWarnings(nodeById, labelsBySegment, b);

        return b.build(normalize(nodeById, canonical, roots));
    }

    // ------------------------------------------------------------ 参数校验

    private void validateArguments(Map<String, ArgumentPayload.RelationNodeInput> nodeById,
                                   GuideRuleSet guide, Map<String, String> labelsBySegment,
                                   boolean requireReferences, boolean requireLabels,
                                   ValidationResult.Builder b) {
        for (ArgumentPayload.RelationNodeInput n : nodeById.values()) {
            String path = "relationNodes." + n.id();
            Optional<RelationKind> kindOpt = RelationKind.parse(n.kind());
            if (kindOpt.isEmpty()) {
                b.error(ErrorCodes.INVALID_RELATION_KIND, "未知关系类型: " + n.kind(), path + ".kind", n.id(), "§5.1");
                continue;
            }
            RelationKind kind = kindOpt.get();
            List<ArgumentPayload.ArgInput> args = n.args() == null ? List.of() : n.args();
            if (args.size() < kind.minArgs() || args.size() > kind.maxArgs()) {
                String expected = kind.minArgs() == kind.maxArgs()
                        ? String.valueOf(kind.minArgs()) : "≥" + kind.minArgs();
                b.error(ErrorCodes.INVALID_ARG_COUNT,
                        kind.name() + " 关系的参数数量应为 " + expected + "，实际为 " + args.size(),
                        path + ".args", n.id(), "§5.2");
                continue;
            }
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < args.size(); i++) {
                ArgumentPayload.ArgInput arg = args.get(i);
                String argPath = path + ".args[" + i + "]";
                if (arg == null) {
                    b.error(ErrorCodes.EMPTY_ARG, "关系参数为空", argPath, n.id(), null);
                    continue;
                }
                boolean hasSegment = arg.segmentId() != null && !arg.segmentId().isBlank();
                boolean hasRelation = arg.relationId() != null && !arg.relationId().isBlank();
                if (hasSegment == hasRelation) {
                    b.error(ErrorCodes.ARG_REFERENCE_AMBIGUOUS, "参数必须且只能引用一个片段或一个子关系",
                            argPath, n.id(), null);
                    continue;
                }
                if (hasSegment) {
                    String segId = arg.segmentId();
                    if (requireReferences && !labelsBySegment.containsKey(segId)) {
                        b.error(ErrorCodes.UNKNOWN_SEGMENT, "关系引用了不属于当前统一切割的片段",
                                argPath, segId, "§5.2");
                        continue;
                    }
                    String label = labelsBySegment.get(segId);
                    if (label != null && !label.isBlank() && !guide.isProposition(label)) {
                        b.error(ErrorCodes.NON_PROPOSITION_IN_RELATION,
                                "非论证成分（" + label + "）不能作为关系参数", argPath, segId, "§4.1");
                    } else if ((label == null || label.isBlank()) && requireLabels) {
                        b.error(ErrorCodes.UNLABELED_SEGMENT, "关系引用的片段尚未标注要素类型",
                                argPath, segId, "§3");
                    }
                } else {
                    String relId = arg.relationId();
                    if (relId.equals(n.id())) {
                        b.error(ErrorCodes.RELATION_SELF_REFERENCE, "关系不能引用自身", argPath, n.id(), null);
                    } else if (!nodeById.containsKey(relId)) {
                        b.error(ErrorCodes.UNKNOWN_RELATION_REF, "关系引用了不存在的子关系: " + relId,
                                argPath, relId, "§5.2");
                    } else if (kind == RelationKind.I && RelationKind.parse(nodeById.get(relId).kind())
                            .filter(RelationKind.I::equals).isEmpty()) {
                        b.error(ErrorCodes.INVALID_ARGUMENT, "同一关系仅可引用命题或已有同一组",
                                argPath, relId, "§5.1.5");
                    }
                }
                String key = hasSegment ? "p:" + arg.segmentId() : "r:" + arg.relationId();
                if (!seen.add(key)) {
                    b.error(ErrorCodes.DUPLICATE_ARG, "同一关系中出现重复参数", argPath, n.id(), "§5.1.2");
                }
            }
        }
    }

    /** J/I 以集合表示。不同编号的等价子树不能在规范化后合并为一个成员。 */
    private static void validateDistinctMembers(Map<String, ArgumentPayload.RelationNodeInput> nodes,
                                                Map<String, String> canonical, ValidationResult.Builder b) {
        for (var node : nodes.values()) {
            if (node.args() == null || RelationKind.parse(node.kind()).filter(k -> !k.ordered()).isEmpty()) {
                continue;
            }
            Map<String, String> memberIds = new HashMap<>();
            for (int i = 0; i < node.args().size(); i++) {
                var arg = node.args().get(i);
                if (arg == null || !canonical.containsKey(arg.relationId())) continue;
                String previous = memberIds.putIfAbsent(canonical.get(arg.relationId()), arg.relationId());
                if (previous != null && !previous.equals(arg.relationId())) {
                    b.error(ErrorCodes.DUPLICATE_ARG, "同一关系中出现结构相同的子关系",
                            "relationNodes." + node.id() + ".args[" + i + "]", node.id(), "§5.1");
                }
            }
        }
    }

    // ------------------------------------------------------------ 规范键

    private int computeKey(String id, Map<String, ArgumentPayload.RelationNodeInput> nodeById,
                           Map<String, String> canonical, Map<String, Integer> depths,
                           Set<String> visiting) {
        if (canonical.containsKey(id)) {
            return depths.getOrDefault(id, 1);
        }
        if (visiting.size() >= maxDepth) { throw new DepthLimitException(); }
        ArgumentPayload.RelationNodeInput node = nodeById.get(id);
        if (node == null) {
            return 0;
        }
        if (!visiting.add(id)) {
            return 0;
        }
        Optional<RelationKind> kind = RelationKind.parse(node.kind());
        if (kind.isEmpty()) {
            visiting.remove(id);
            canonical.put(id, "INVALID:" + id);
            depths.put(id, 1);
            return 1;
        }
        List<String> keys = new ArrayList<>();
        int childDepth = 0;
        if (node.args() != null) {
            for (ArgumentPayload.ArgInput a : node.args()) {
                if (a == null) {
                    continue;
                }
                if (a.segmentId() != null && !a.segmentId().isBlank()) {
                    keys.add("P:" + a.segmentId());
                } else if (a.relationId() != null) {
                    int d = computeKey(a.relationId(), nodeById, canonical, depths, visiting);
                    childDepth = Math.max(childDepth, d);
                    keys.add(canonical.getOrDefault(a.relationId(), "R:" + a.relationId()));
                }
            }
        }
        List<String> effective = kind.get().ordered() ? keys : new ArrayList<>(new TreeSet<>(keys));
        long chars = kind.get().name().length() + 2L + Math.max(0, effective.size() - 1);
        for (String key : effective) { chars += key.length(); }
        long storedChars = canonical.values().stream().mapToLong(String::length).sum();
        if (chars > MAX_EXPRESSION_CHARS || storedChars + chars > MAX_TOTAL_EXPRESSION_CHARS) {
            throw new ExpansionLimitException();
        }
        canonical.put(id, kind.get().name() + "(" + String.join(",", effective) + ")");
        depths.put(id, childDepth + 1);
        visiting.remove(id);
        return childDepth + 1;
    }

    private NormalizedRelations normalize(Map<String, ArgumentPayload.RelationNodeInput> nodeById,
                                          Map<String, String> canonical, List<String> roots) {
        List<NormalizedRelations.NormalizedNode> nodes = new ArrayList<>();
        for (ArgumentPayload.RelationNodeInput n : nodeById.values()) {
            Optional<RelationKind> kind = RelationKind.parse(n.kind());
            if (kind.isEmpty()) {
                continue;
            }
            List<NormalizedRelations.Arg> args = new ArrayList<>();
            if (n.args() != null) {
                for (ArgumentPayload.ArgInput a : n.args()) {
                    if (a == null) {
                        continue;
                    }
                    if (a.segmentId() != null && !a.segmentId().isBlank()) {
                        args.add(new NormalizedRelations.SegmentArg(a.segmentId()));
                    } else if (a.relationId() != null) {
                        args.add(new NormalizedRelations.NodeArg(a.relationId()));
                    }
                }
            }
            nodes.add(new NormalizedRelations.NormalizedNode(n.id(), kind.get(), args,
                    canonical.getOrDefault(n.id(), "")));
        }
        List<String> validRoots = roots == null ? List.of()
                : roots.stream().filter(nodeById::containsKey).distinct().toList();
        Map<String, String> canonicalByNode = new LinkedHashMap<>();
        for (var n : nodes) {
            canonicalByNode.put(n.nodeId(), n.canonicalKey());
        }
        return new NormalizedRelations(nodes, validRoots, canonicalByNode);
    }

    // ------------------------------------------------------------ 环检测

    private List<String> findCycle(Map<String, List<String>> graph) {
        Map<String, Integer> color = new HashMap<>();
        List<String> path = new ArrayList<>();
        for (String start : graph.keySet()) {
            List<String> cycle = dfs(start, graph, color, path);
            if (cycle != null) {
                return cycle;
            }
        }
        return null;
    }

    private List<String> dfs(String node, Map<String, List<String>> graph,
                                    Map<String, Integer> color, List<String> path) {
        int c = color.getOrDefault(node, 0);
        if (c == 1) {
            int idx = path.indexOf(node);
            List<String> cycle = new ArrayList<>(path.subList(idx < 0 ? 0 : idx, path.size()));
            cycle.add(node);
            return cycle;
        }
        if (c == 2) {
            return null;
        }
        if (path.size() >= maxDepth) { throw new DepthLimitException(); }
        color.put(node, 1);
        path.add(node);
        for (String next : graph.getOrDefault(node, List.of())) {
            List<String> cycle = dfs(next, graph, color, path);
            if (cycle != null) {
                return cycle;
            }
        }
        path.remove(path.size() - 1);
        color.put(node, 2);
        return null;
    }

    // ------------------------------------------------------------ 语义提示

    private void semanticWarnings(Map<String, ArgumentPayload.RelationNodeInput> nodeById,
                                  Map<String, String> labels, ValidationResult.Builder b) {
        Map<String, Boolean> matchSourceWarnings = new HashMap<>();
        for (ArgumentPayload.RelationNodeInput n : nodeById.values()) {
            Optional<RelationKind> kindOpt = RelationKind.parse(n.kind());
            if (kindOpt.isEmpty() || n.args() == null || n.args().size() != 2) {
                continue;
            }
            String from = labelOf(n.args().get(0), labels);
            String to = labelOf(n.args().get(1), labels);
            if (kindOpt.get() == RelationKind.S && isIndividualNorm(from) && isGeneral(to)) {
                b.warn(ErrorCodes.UNUSUAL_SUPPORT_DIRECTION,
                        "个别规范判断支持一般规范/事实判断在理论上少见，请复核",
                        "relationNodes." + n.id(), n.id(), "§5.1.1");
            }
            if (kindOpt.get() == RelationKind.M) {
                var target = n.args().getLast();
                if (matchedTargetIsNotGeneral(to) || (target != null && target.relationId() != null)) {
                    b.warn(ErrorCodes.MATCH_TARGET_NOT_GENERAL,
                            "匹配的被匹配者通常是一般规范或一般事实判断，请复核",
                            "relationNodes." + n.id() + ".args[1]", n.id(), "§5.1.3");
                }
                if (atypicalMatchSource(n.args().getFirst(), nodeById, labels, matchSourceWarnings)) {
                    b.warn("MATCH_SOURCE_NOT_INDIVIDUAL",
                            "匹配者通常是个别判断或由个别判断构成的组合，请复核",
                            "relationNodes." + n.id() + ".args[0]", n.id(), "§5.1.3");
                }
            }
            if (kindOpt.get() == RelationKind.A) {
                String targetKind = null;
                ArgumentPayload.ArgInput target = n.args().get(1);
                if (target != null && target.relationId() != null) {
                    ArgumentPayload.RelationNodeInput child = nodeById.get(target.relationId());
                    targetKind = child == null ? null : child.kind();
                }
                if (targetKind != null && !"S".equalsIgnoreCase(targetKind)) {
                    b.warn(ErrorCodes.ATTACK_NON_SUPPORT,
                            "指南对攻击非支持关系的表述与例句存在边界，建议记录理由并提请复核",
                            "relationNodes." + n.id(), n.id(), "§5.1.4");
                }
            }
        }
    }

    private static boolean atypicalMatchSource(ArgumentPayload.ArgInput arg,
                                               Map<String, ArgumentPayload.RelationNodeInput> nodes,
                                               Map<String, String> labels, Map<String, Boolean> cachedWarnings) {
        if (arg == null) return false;
        if (arg.relationId() == null) return isGeneral(labelOf(arg, labels));
        var child = nodes.get(arg.relationId());
        if (child == null || child.args() == null) return false;
        Boolean cached = cachedWarnings.get(child.id());
        if (cached != null) return cached;
        boolean atypical = !"J".equalsIgnoreCase(child.kind()) || child.args().stream()
                .anyMatch(member -> atypicalMatchSource(member, nodes, labels, cachedWarnings));
        cachedWarnings.put(child.id(), atypical);
        return atypical;
    }

    private static String labelOf(ArgumentPayload.ArgInput arg, Map<String, String> labels) {
        if (arg == null || arg.segmentId() == null) {
            return null;
        }
        return labels.get(arg.segmentId());
    }

    private static boolean isIndividualNorm(String code) {
        return "SM".equals(code) || "SM-C".equals(code);
    }

    private static boolean isGeneral(String code) {
        return code != null && (code.startsWith("GM") || "GF".equals(code));
    }

    private static boolean matchedTargetIsNotGeneral(String code) {
        return code != null && !code.isBlank() && !isGeneral(code);
    }

    private static boolean isUuid(String raw) {
        try {
            return java.util.UUID.fromString(raw).toString().equalsIgnoreCase(raw);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
