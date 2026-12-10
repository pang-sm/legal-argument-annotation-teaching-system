package com.nju.lawarg.adjudication.application;

import com.nju.lawarg.common.ErrorCodes;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.adjudication.domain.AdjudicationDecision;
import com.nju.lawarg.adjudication.infrastructure.AdjudicationRepository;
import com.nju.lawarg.adjudication.infrastructure.ComparisonRoundRepository;
import com.nju.lawarg.annotation.infrastructure.SnapshotRepository;
import com.nju.lawarg.argument.domain.ArgumentPayload;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.Json;
import com.nju.lawarg.common.port.SnapshotReadPort;
import com.nju.lawarg.common.port.TaskContext;
import com.nju.lawarg.guide.application.GuideService;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import org.springframework.stereotype.Service;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Replays decisions for one fixed segmentation; it does not authorize or persist commands. */
@Service
public class AdjudicationMaterializer {
    private final GuideService guides;
    private final AdjudicationRepository repository;
    private final SnapshotRepository snapshots;

    private final ComparisonRoundRepository rounds;

    public AdjudicationMaterializer(GuideService guides, AdjudicationRepository repository,
                                   SnapshotRepository snapshots, ComparisonRoundRepository rounds) {
        this.guides = guides;
        this.repository = repository;
        this.snapshots = snapshots;
        this.rounds = rounds;
    }

    String validateRelabel(RelationPreview preview, UUID taskId, TaskContext ctx, UUID roundId, Set<String> segments,
                          com.nju.lawarg.argument.application.RelationValidator validator) {
        Materialized current = materialize(taskId, ctx, roundId);
        Map<String, ArgumentPayload.RelationNodeInput> nodes = new LinkedHashMap<>();
        for (var node : current.payload().relationNodes()) { nodes.put(node.id(), node); }
        Map<String, String> references = new HashMap<>();
        for (String id : nodes.keySet()) {
            references.put(canonicalOfPayloadNode(id, nodes), id);
            references.put(id, id);
        }
        var candidate = resolveRelabel(preview.node(), references, UUID.randomUUID());
        if (candidate == null) {
            throw ApiException.unprocessable(ErrorCodes.UNRESOLVED_RELATION, "重标关系的子关系尚未裁定或不存在");
        }
        nodes.put(candidate.id(), candidate);
        Map<String, String> labels = new HashMap<>();
        for (String segment : segments) { labels.put(segment, ""); }
        for (var element : current.payload().elements()) { labels.put(element.segmentId(), element.labelCode()); }
        var payload = new ArgumentPayload("1.0", current.payload().elements(),
                new ArrayList<>(nodes.values()), List.of(candidate.id()));
        var result = validator.validate(payload, guides.ruleSet(ctx.guideVersionId()), labels, true, false);
        if (!result.ok()) {
            throw ApiException.unprocessable(ErrorCodes.RELATION_INVALID, "重标关系结构校验未通过",
                    result.errors().stream().map(com.nju.lawarg.argument.application.ValidationResult.Issue::toDetails).toList());
        }
        return canonicalOfPayloadNode(candidate.id(), nodes);
    }
    // ------------------------------------------------------------ 物化

    record Materialized(ArgumentPayload payload, String payloadJson, Map<String, String> elementSources,
                                List<UUID> decisionIds, boolean graphConfirmed,
                                Map<String, AdjudicationDecision> relationDecisions, Set<String> revokedTargets) {
    }

    record RelationPreview(String canonicalKey, ArgumentPayload.RelationNodeInput node) {
    }

    record FrozenRelation(List<SnapshotReadPort.RelationItem> nodes) {}

    Materialized empty() {
        var payload = new ArgumentPayload(ArgumentPayload.currentSchemaVersion(), List.of(), List.of(), List.of());
        return new Materialized(payload, Json.write(payload), Map.of(), List.of(), false, Map.of(), Set.of());
    }

    Materialized materialize(UUID taskId, TaskContext ctx, UUID roundId) {
        return materialize(taskId, ctx, roundId, false);
    }

    Materialized materializeLegacyReceipt(UUID taskId, TaskContext ctx) {
        return materialize(taskId, ctx, null, true);
    }

    private Materialized materialize(UUID taskId, TaskContext ctx, UUID roundId, boolean legacyNodeIds) {
        GuideRuleSet guide = guides.ruleSet(ctx.guideVersionId());
        List<AdjudicationDecision> decisions = repository.decisions(taskId);
        Set<UUID> revoked = new HashSet<>();
        Set<String> revokedTargets = new HashSet<>();
        Map<String, AdjudicationDecision> elementDecisions = new LinkedHashMap<>();
        Map<String, AdjudicationDecision> relationDecisions = new LinkedHashMap<>();
        boolean graphConfirmed = false;

        for (AdjudicationDecision d : decisions) {
            if (!d.segVersionId().equals(ctx.activeSegId()) || !Objects.equals(d.comparisonRoundId(), roundId)) {
                continue;
            }
            if (d.revoke()) {
                graphConfirmed = false;
                revoked.add(d.previousDecisionId());
                if ("ELEMENT".equals(d.targetKind())) {
                    AdjudicationDecision current = elementDecisions.get(d.targetKey());
                    if (current != null && current.id().equals(d.previousDecisionId())) {
                        elementDecisions.remove(d.targetKey());
                    }
                } else if ("RELATION".equals(d.targetKind())) {
                    AdjudicationDecision rel = relationDecisions.get(d.targetKey());
                    if (rel != null && rel.id().equals(d.previousDecisionId())) {
                        relationDecisions.remove(d.targetKey());
                        revokedTargets.add(d.targetKey());
                    }
                }
                continue;
            }
            if ("CONFIRM_GRAPH".equals(d.action())) {
                graphConfirmed = true;
                continue;
            }
            if (revoked.contains(d.id())) {
                continue;
            }
            if ("ELEMENT".equals(d.targetKind())) {
                elementDecisions.put(d.targetKey(), d);
                graphConfirmed = false; // 结构变更后需重新复核图示
            } else if ("RELATION".equals(d.targetKind())) {
                relationDecisions.put(d.targetKey(), d);
                revokedTargets.remove(d.targetKey());
                graphConfirmed = false;
            }
        }

        Map<String, ArgumentPayload.ElementInput> elements = new LinkedHashMap<>();
        Map<String, String> sources = new LinkedHashMap<>();
        for (var entry : elementDecisions.entrySet()) {
            AdjudicationDecision d = entry.getValue();
            String segId = entry.getKey();
            String label = null;
            String proposition = null;
            if ("ADOPT".equals(d.action())) {
                SnapshotReadPort.SnapshotView source = requireValidSource(taskId, d.sourceSnapshotId());
                for (var e : source.elements()) {
                    if (e.segmentId().equals(segId)) {
                        label = e.labelCode();
                        proposition = e.propositionText();
                    }
                }
                if (label == null) {
                    continue;
                }
            } else {
                JsonNode value = Json.readTree(d.decidedValue());
                label = value.path("labelCode").asText(null);
                proposition = value.hasNonNull("propositionText") ? value.get("propositionText").asText() : null;
            }
            if (label != null && guide.hasLabel(label)) {
                elements.put(segId, new ArgumentPayload.ElementInput(segId, label, proposition));
                sources.put(segId, d.id().toString());
            }
        }

        Map<String, ArgumentPayload.RelationNodeInput> nodes = new LinkedHashMap<>();
        List<String> roots = new ArrayList<>();
        Map<String, String> rootByCanonical = new LinkedHashMap<>();
        List<UUID> decisionIds = new ArrayList<>(elementDecisions.values().stream()
                .map(AdjudicationDecision::id).toList());

        List<AdjudicationDecision> pendingRelabels = new ArrayList<>();
        for (AdjudicationDecision d : relationDecisions.values()) {
            decisionIds.add(d.id());
            if ("EXCLUDE".equals(d.action())) {
                continue;
            }
            if ("ADOPT".equals(d.action()) || "KEEP_CURRENT".equals(d.action())) {
                var sourceNodes = "KEEP_CURRENT".equals(d.action())
                        ? retainedNodes(d)
                        : requireValidSource(taskId, d.sourceSnapshotId()).relationNodes();
                Map<String, SnapshotReadPort.RelationItem> byId = new HashMap<>();
                for (var n : sourceNodes) {
                    byId.put(n.nodeId(), n);
                }
                UUID namespace = legacyNodeIds ? d.id() : d.sourceSnapshotId();
                String rootId = copySubtree(d.sourceItemId(), byId, namespace, nodes);
                if (rootId == null) {
                    continue;
                }
                String canonical = canonicalOfPayloadNode(rootId, nodes);
                if (rootByCanonical.containsKey(canonical)) {
                    continue;
                }
                rootByCanonical.put(canonical, rootId);
                roots.add(rootId);
            } else {
                pendingRelabels.add(d);
            }
        }

        // 重标关系可能引用其他已物化关系，按依赖顺序多轮解析
        Map<String, String> canonicalToNode = new HashMap<>();
        for (var entry : rootByCanonical.entrySet()) {
            canonicalToNode.put(entry.getKey(), entry.getValue());
        }
        for (String id : nodes.keySet()) {
            canonicalToNode.put(canonicalOfPayloadNode(id, nodes), id);
            canonicalToNode.put(id, id);
        }
        boolean progress = true;
        while (!pendingRelabels.isEmpty() && progress) {
            progress = false;
            List<AdjudicationDecision> remaining = new ArrayList<>();
            for (AdjudicationDecision d : pendingRelabels) {
                RelationPreview preview = relationFromJson(Json.readTree(d.decidedValue()), guide);
                if (preview == null) {
                    continue;
                }
                ArgumentPayload.RelationNodeInput built = resolveRelabel(preview.node(), canonicalToNode, d.id());
                if (built == null) {
                    remaining.add(d);
                    continue;
                }
                progress = true;
                nodes.put(built.id(), built);
                String canonical = canonicalOfPayloadNode(built.id(), nodes);
                if (!rootByCanonical.containsKey(canonical)) {
                    rootByCanonical.put(canonical, built.id());
                    roots.add(built.id());
                    canonicalToNode.put(canonical, built.id());
                }
            }
            pendingRelabels = remaining;
        }
        if (!pendingRelabels.isEmpty()) {
            throw ApiException.unprocessable(ErrorCodes.UNRESOLVED_RELATION, "裁定关系引用了尚未确定的子关系，请先完成依赖关系裁定");
        }

        ArgumentPayload payload = new ArgumentPayload(ArgumentPayload.currentSchemaVersion(),
                new ArrayList<>(elements.values()), new ArrayList<>(nodes.values()), roots);
        return new Materialized(payload, Json.write(payload), sources, decisionIds, graphConfirmed,
                Map.copyOf(relationDecisions), Set.copyOf(revokedTargets));
    }

    private List<SnapshotReadPort.RelationItem> retainedNodes(AdjudicationDecision decision) {
        if (rounds.hasInvalidFinalDependencies(decision.sourceSnapshotId())) {
            throw ApiException.conflict("COMPARISON_BASE_SOURCE_INVALID", "保留结构的基准最终成果有来源失效，请撤销该决定");
        }
        return Json.read(decision.decidedValue(), FrozenRelation.class).nodes();
    }

    private SnapshotReadPort.SnapshotView requireValidSource(UUID taskId, UUID snapshotId) {
        var source = snapshots.load(taskId, snapshotId);
        if (!source.valid()) {
            throw ApiException.conflict(ErrorCodes.STALE_INPUT, "裁定来源提交已失效");
        }
        return source;
    }

    static FrozenRelation freezeSubtree(SnapshotReadPort.SnapshotView snapshot, String rootId) {
        Map<String, SnapshotReadPort.RelationItem> byId = new HashMap<>();
        snapshot.relationNodes().forEach(node -> byId.put(node.nodeId(), node));
        Map<String, SnapshotReadPort.RelationItem> selected = new LinkedHashMap<>();
        collectSubtree(rootId, byId, selected);
        return new FrozenRelation(List.copyOf(selected.values()));
    }

    private static void collectSubtree(String id, Map<String, SnapshotReadPort.RelationItem> byId,
                                       Map<String, SnapshotReadPort.RelationItem> selected) {
        var node = byId.get(id);
        if (selected.putIfAbsent(id, node) == null) {
            node.args().stream().filter(SnapshotReadPort.ArgumentItem::relationRef)
                    .forEach(arg -> collectSubtree(arg.segmentOrRelationId(), byId, selected));
        }
    }

    private String copySubtree(String sourceNodeId, Map<String, SnapshotReadPort.RelationItem> byId,
                               UUID namespace, Map<String, ArgumentPayload.RelationNodeInput> out) {
        if (!byId.containsKey(sourceNodeId)) {
            return null;
        }
        UUID newId = UUID.nameUUIDFromBytes((namespace + ":" + sourceNodeId).getBytes(StandardCharsets.UTF_8));
        String id = newId.toString();
        if (out.containsKey(id)) {
            return id;
        }
        SnapshotReadPort.RelationItem item = byId.get(sourceNodeId);
        List<ArgumentPayload.ArgInput> args = new ArrayList<>();
        for (var arg : item.args()) {
            if (arg.relationRef()) {
                String child = copySubtree(arg.segmentOrRelationId(), byId, namespace, out);
                if (child == null) {
                    return null;
                }
                args.add(new ArgumentPayload.ArgInput(null, child));
            } else {
                args.add(new ArgumentPayload.ArgInput(arg.segmentOrRelationId(), null));
            }
        }
        out.put(id, new ArgumentPayload.RelationNodeInput(id, item.kind(), args));
        return id;
    }

    private ArgumentPayload.RelationNodeInput resolveRelabel(ArgumentPayload.RelationNodeInput node,
                                                             Map<String, String> canonicalToNode,
                                                             UUID decisionId) {
        List<ArgumentPayload.ArgInput> args = new ArrayList<>();
        for (var arg : node.args()) {
            if (arg.relationId() != null && !arg.relationId().isBlank()) {
                String target = canonicalToNode.get(arg.relationId());
                if (target == null) {
                    return null;
                }
                args.add(new ArgumentPayload.ArgInput(null, target));
            } else {
                args.add(arg);
            }
        }
        String id = UUID.nameUUIDFromBytes((decisionId + ":relabel").getBytes(StandardCharsets.UTF_8))
                .toString();
        return new ArgumentPayload.RelationNodeInput(id, node.kind(), args);
    }

    RelationPreview relationFromJson(JsonNode value, GuideRuleSet guide) {
        if (value == null || !value.hasNonNull("kind") || !value.path("args").isArray()) {
            return null;
        }
        String kind = value.get("kind").asText().trim().toUpperCase(java.util.Locale.ROOT);
        if (com.nju.lawarg.argument.domain.RelationKind.parse(kind).isEmpty()) {
            return null;
        }
        List<ArgumentPayload.ArgInput> args = new ArrayList<>();
        int index = 0;
        for (JsonNode arg : value.path("args")) {
            int references = (arg.hasNonNull("segmentId") ? 1 : 0)
                    + (arg.hasNonNull("childKey") ? 1 : 0) + (arg.hasNonNull("relationId") ? 1 : 0);
            if (references != 1) { return null; }
            if (arg.hasNonNull("segmentId")) {
                args.add(new ArgumentPayload.ArgInput(arg.get("segmentId").asText(), null));
            } else if (arg.hasNonNull("childKey")) {
                args.add(new ArgumentPayload.ArgInput(null, arg.get("childKey").asText()));
            } else if (arg.hasNonNull("relationId")) {
                args.add(new ArgumentPayload.ArgInput(null, arg.get("relationId").asText()));
            } else {
                return null;
            }
            index++;
        }
        if (index == 0) {
            return null;
        }
        ArgumentPayload.RelationNodeInput node = new ArgumentPayload.RelationNodeInput(
                UUID.randomUUID().toString(), kind.toUpperCase(), args);
        return new RelationPreview(canonicalFromParts(kind.toUpperCase(), args), node);
    }

    private static String canonicalFromParts(String kind, List<ArgumentPayload.ArgInput> args) {
        List<String> parts = new ArrayList<>();
        for (var a : args) {
            parts.add(a.segmentId() != null ? "P:" + a.segmentId() : a.relationId());
        }
        boolean ordered = com.nju.lawarg.argument.domain.RelationKind.parse(kind)
                .map(com.nju.lawarg.argument.domain.RelationKind::ordered).orElse(true);
        List<String> effective = ordered ? parts : new ArrayList<>(new java.util.TreeSet<>(parts));
        return kind + "(" + String.join(",", effective) + ")";
    }

    static String canonicalOf(SnapshotReadPort.SnapshotView snapshot,
                                      SnapshotReadPort.RelationItem node) {
        Map<String, SnapshotReadPort.RelationItem> byId = new HashMap<>();
        for (var n : snapshot.relationNodes()) {
            byId.put(n.nodeId(), n);
        }
        return canonicalOfNode(node.nodeId(), byId);
    }

    private static String canonicalOfNode(String nodeId,
                                          Map<String, SnapshotReadPort.RelationItem> byId) {
        SnapshotReadPort.RelationItem node = byId.get(nodeId);
        if (node == null) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (var arg : node.args()) {
            if (arg.relationRef()) {
                String child = canonicalOfNode(arg.segmentOrRelationId(), byId);
                parts.add(child == null ? "?" : child);
            } else {
                parts.add("P:" + arg.segmentOrRelationId());
            }
        }
        List<String> effective = "J".equals(node.kind()) || "I".equals(node.kind())
                ? new ArrayList<>(new java.util.TreeSet<>(parts)) : parts;
        return node.kind() + "(" + String.join(",", effective) + ")";
    }

    private static String canonicalOfPayloadNode(String nodeId,
                                                 Map<String, ArgumentPayload.RelationNodeInput> byId) {
        ArgumentPayload.RelationNodeInput node = byId.get(nodeId);
        if (node == null) {
            return "?";
        }
        List<String> parts = new ArrayList<>();
        for (var arg : node.args()) {
            if (arg.segmentId() != null) {
                parts.add("P:" + arg.segmentId());
            } else {
                parts.add(canonicalOfPayloadNode(arg.relationId(), byId));
            }
        }
        List<String> effective = "J".equals(node.kind()) || "I".equals(node.kind())
                ? new ArrayList<>(new java.util.TreeSet<>(parts)) : parts;
        return node.kind() + "(" + String.join(",", effective) + ")";
    }

}
