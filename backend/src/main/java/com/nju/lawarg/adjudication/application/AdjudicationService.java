package com.nju.lawarg.adjudication.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.adjudication.domain.AdjudicationDecision;
import com.nju.lawarg.adjudication.domain.ReviewIssue;
import com.nju.lawarg.adjudication.infrastructure.AdjudicationRepository;
import com.nju.lawarg.annotation.application.AnnotationService;
import com.nju.lawarg.annotation.application.SegmentationService;
import com.nju.lawarg.annotation.infrastructure.ReceiptRepository;
import com.nju.lawarg.annotation.infrastructure.SnapshotRepository;
import com.nju.lawarg.annotation.infrastructure.ValidityRepository;
import com.nju.lawarg.argument.application.DifferenceEngine;
import com.nju.lawarg.argument.application.ExpressionFormatter;
import com.nju.lawarg.argument.application.RelationValidator;
import com.nju.lawarg.argument.application.ValidationResult;
import com.nju.lawarg.argument.domain.ArgumentPayload;
import com.nju.lawarg.argument.domain.NormalizedRelations;
import com.nju.lawarg.argument.graph.GraphProjector;
import com.nju.lawarg.argument.graph.GraphView;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.common.Json;
import com.nju.lawarg.common.port.ReviewProgressPort;
import com.nju.lawarg.common.port.SnapshotReadPort;
import com.nju.lawarg.common.port.TaskContext;
import com.nju.lawarg.common.port.TaskContextPort;
import com.nju.lawarg.common.port.TaskMemberPort;
import com.nju.lawarg.common.port.TaskPointerPort;
import com.nju.lawarg.common.port.UserDirectoryPort;
import com.nju.lawarg.guide.application.GuideService;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.application.CurrentUserHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class AdjudicationService implements ReviewProgressPort {

    public record ComparisonResult(String segVersionId, List<SubmissionInfo> submissions,
                                   List<PairDiff> differences) {
    }

    public record SubmissionInfo(String snapshotId, String ownerId, String ownerName, String submittedAt,
                                 int elementCount, int relationCount) {
    }

    public record PairDiff(String snapshotA, String snapshotB, DifferenceEngine.Report report) {
    }

    public record FinalizeResult(String finalSnapshotId, String contentHash, int decisionCount) {
    }

    private final AuthorizationPolicy auth;
    private final TaskContextPort taskContext;
    private final TaskMemberPort taskMembers;
    private final TaskPointerPort taskPointers;
    private final GuideService guides;
    private final SegmentationService segmentation;
    private final AnnotationService annotations;
    private final SnapshotRepository snapshots;
    private final AdjudicationRepository repository;
    private final ValidityRepository validity;
    private final RelationValidator validator;
    private final ExpressionFormatter formatter;
    private final GraphProjector projector;
    private final DifferenceEngine differenceEngine;
    private final UserDirectoryPort users;
    private final ReceiptRepository receipts;
    private final com.nju.lawarg.common.port.TaskLockPort taskLocks;
    private final com.nju.lawarg.common.AuditLog auditLog;

    public AdjudicationService(AuthorizationPolicy auth, TaskContextPort taskContext, TaskMemberPort taskMembers,
                               TaskPointerPort taskPointers, GuideService guides,
                               SegmentationService segmentation, AnnotationService annotations,
                               SnapshotRepository snapshots, AdjudicationRepository repository,
                               ValidityRepository validity, RelationValidator validator,
                               ExpressionFormatter formatter, GraphProjector projector,
                               DifferenceEngine differenceEngine, UserDirectoryPort users,
                               ReceiptRepository receipts,
                               com.nju.lawarg.common.port.TaskLockPort taskLocks,
                               com.nju.lawarg.common.AuditLog auditLog) {
        this.auth = auth;
        this.taskContext = taskContext;
        this.taskMembers = taskMembers;
        this.taskPointers = taskPointers;
        this.guides = guides;
        this.segmentation = segmentation;
        this.annotations = annotations;
        this.snapshots = snapshots;
        this.repository = repository;
        this.validity = validity;
        this.validator = validator;
        this.formatter = formatter;
        this.projector = projector;
        this.differenceEngine = differenceEngine;
        this.users = users;
        this.receipts = receipts;
        this.taskLocks = taskLocks;
        this.auditLog = auditLog;
    }

    // ------------------------------------------------------------ 对照

    public ComparisonResult compare(UUID taskId, List<UUID> snapshotIds) {
        auth.requireTaskAdjudicator(taskId);
        TaskContext ctx = taskContext.context(taskId);
        if (ctx.activeSegId() == null) {
            throw ApiException.conflict("NO_UNIFIED_SEGMENTATION", "任务尚未确认统一切割");
        }
        List<SnapshotReadPort.SnapshotView> views = new ArrayList<>();
        if (snapshotIds == null || snapshotIds.isEmpty()) {
            views.addAll(annotations.personalSnapshots(taskId, ctx.activeSegId()));
        } else {
            for (UUID id : new LinkedHashSet<>(snapshotIds)) {
                SnapshotReadPort.SnapshotView view = snapshots.load(taskId, id);
                if (!"PERSONAL".equals(view.sourceKind())) {
                    throw ApiException.unprocessable("NOT_A_SUBMISSION", "只能比较个人独立提交");
                }
                views.add(view);
            }
        }
        List<SubmissionInfo> infos = new ArrayList<>();
        for (var v : views) {
            String name = v.ownerId() == null ? "未知"
                    : users.find(v.ownerId()).map(UserDirectoryPort.UserSummary::displayName).orElse("未知");
            infos.add(new SubmissionInfo(v.snapshotId().toString(), String.valueOf(v.ownerId()), name,
                    v.submittedAt().toString(), v.elements().size(), v.relationNodes().size()));
        }
        List<PairDiff> diffs = new ArrayList<>();
        for (int i = 0; i < views.size(); i++) {
            for (int j = i + 1; j < views.size(); j++) {
                var a = views.get(i);
                var b = views.get(j);
                var report = differenceEngine.compare(a, b,
                        snapshots.segmentEnds(a.segVersionId()), snapshots.segmentEnds(b.segVersionId()));
                diffs.add(new PairDiff(a.snapshotId().toString(), b.snapshotId().toString(), report));
            }
        }
        return new ComparisonResult(ctx.activeSegId().toString(), infos, diffs);
    }

    // ------------------------------------------------------------ 裁定草稿

    public AdjudicationDraftView getDraft(UUID taskId) {
        CurrentUser actor = requireAdjudicator(taskId);
        TaskContext ctx = taskContext.context(taskId);
        if (ctx.activeSegId() == null) {
            throw ApiException.conflict("NO_UNIFIED_SEGMENTATION", "任务尚未确认统一切割");
        }
        Materialized m = materialize(taskId, ctx, actor);
        return view(taskId, ctx, m);
    }

    @Transactional
    public AdjudicationDraftView decide(UUID taskId, DecisionInput input) {
        CurrentUser actor = requireAdjudicator(taskId);
        taskLocks.lockTask(taskId);
        TaskContext ctx = taskContext.context(taskId);
        if (ctx.activeSegId() == null) {
            throw ApiException.conflict("NO_UNIFIED_SEGMENTATION", "任务尚未确认统一切割");
        }
        var draft = repository.draft(taskId).orElse(null);
        long currentRevision = draft == null ? 0 : draft.revision();
        if (input.expectedRevision() != null && input.expectedRevision() != currentRevision) {
            throw ApiException.stale("STALE_REVISION", "裁定草稿已在其他终端更新，请重新加载", currentRevision);
        }
        GuideRuleSet guide = guides.ruleSet(ctx.guideVersionId());
        Set<String> segments = new HashSet<>();
        for (var s : segmentation.segments(ctx.activeSegId())) {
            segments.add(s.id().toString());
        }

        String action = input.action() == null ? "" : input.action().toUpperCase();
        String targetKind = input.targetKind() == null ? "" : input.targetKind().toUpperCase();
        String targetKey;
        String sourceItemId = input.sourceItemId();
        UUID sourceSnapshotId = input.sourceSnapshotId();
        String decidedValue = null;

        switch (action) {
            case "ADOPT" -> {
                if (sourceSnapshotId == null || sourceItemId == null) {
                    throw ApiException.invalid("MISSING_SOURCE", "采纳必须引用真实来源快照与来源项");
                }
                SnapshotReadPort.SnapshotView source = snapshots.load(taskId, sourceSnapshotId);
                if (!"PERSONAL".equals(source.sourceKind())) {
                    throw ApiException.unprocessable("NOT_A_SUBMISSION", "采纳来源必须是个人独立提交");
                }
                if (!source.segVersionId().equals(ctx.activeSegId())) {
                    throw ApiException.conflict("STALE_INPUT", "来源提交基于旧切割版本，不能作为有效裁定来源");
                }
                if (!source.valid()) {
                    throw ApiException.conflict("STALE_INPUT", "来源提交已失效");
                }
                if ("ELEMENT".equals(targetKind)) {
                    String segId = input.targetKey() == null ? sourceItemId : input.targetKey();
                    if (!segments.contains(segId)) {
                        throw ApiException.unprocessable("UNKNOWN_SEGMENT", "目标片段不属于当前统一切割");
                    }
                    boolean found = source.elements().stream()
                            .anyMatch(e -> e.segmentId().equals(segId));
                    if (!found) {
                        throw ApiException.unprocessable("SOURCE_ITEM_MISSING", "来源提交中没有该片段的标注");
                    }
                    targetKey = segId;
                    sourceItemId = segId;
                } else if ("RELATION".equals(targetKind)) {
                    final String itemId = sourceItemId;
                    var node = source.relationNodes().stream()
                            .filter(n -> n.nodeId().equals(itemId))
                            .findFirst()
                            .orElseThrow(() -> ApiException.unprocessable("SOURCE_ITEM_MISSING",
                                    "来源提交中没有该关系节点"));
                    targetKey = canonicalOf(source, node);
                } else {
                    throw ApiException.invalid("INVALID_TARGET_KIND", "采纳只支持 ELEMENT 或 RELATION");
                }
            }
            case "RELABEL" -> {
                if (input.newValue() == null || input.newValue().isNull()) {
                    throw ApiException.invalid("MISSING_VALUE", "重标必须给出新值");
                }
                decidedValue = Json.write(input.newValue());
                if ("ELEMENT".equals(targetKind)) {
                    targetKey = input.targetKey();
                    if (targetKey == null || !segments.contains(targetKey)) {
                        throw ApiException.unprocessable("UNKNOWN_SEGMENT", "目标片段不属于当前统一切割");
                    }
                    String label = input.newValue().path("labelCode").asText("");
                    if (!guide.hasLabel(label)) {
                        throw ApiException.unprocessable("UNKNOWN_LABEL", "未知标签: " + label);
                    }
                } else if ("RELATION".equals(targetKind)) {
                    var preview = relationFromJson(input.newValue(), guide);
                    targetKey = preview.canonicalKey();
                    if (targetKey == null) {
                        throw ApiException.unprocessable("RELATION_INVALID", "重标的关系结构不合法");
                    }
                } else {
                    throw ApiException.invalid("INVALID_TARGET_KIND", "重标只支持 ELEMENT 或 RELATION");
                }
            }
            case "REVOKE" -> {
                if (input.previousDecisionId() == null) {
                    throw ApiException.invalid("MISSING_PREVIOUS", "撤销必须引用前序决定");
                }
                AdjudicationDecision previous = repository.findDecision(input.previousDecisionId())
                        .orElseThrow(() -> ApiException.notFound("前序决定不存在"));
                if (!previous.taskId().equals(taskId)) {
                    throw ApiException.unprocessable("CROSS_TASK", "前序决定不属于本任务");
                }
                targetKind = previous.targetKind();
                targetKey = previous.targetKey();
            }
            case "CONFIRM_GRAPH" -> {
                targetKind = "GRAPH";
                targetKey = "GRAPH";
            }
            default -> throw ApiException.invalid("INVALID_ACTION",
                    "决定动作只能为 ADOPT、RELABEL、REVOKE 或 CONFIRM_GRAPH");
        }

        if (input.reason() == null || input.reason().isBlank()) {
            throw ApiException.invalid("MISSING_REASON", "裁定决定必须说明理由");
        }

        UUID decisionId = UUID.randomUUID();
        AdjudicationDecision decision = new AdjudicationDecision(decisionId, taskId, ctx.activeSegId(),
                targetKind, targetKey, sourceSnapshotId, sourceItemId, decidedValue, action,
                input.reason().trim(), actor.userId(), input.previousDecisionId(), Instant.now());
        repository.insertDecision(decision);

        // 结构变更使原最终成果退出当前有效状态，但保留其正文与来源
        if (ctx.currentFinalId() != null && !"CONFIRM_GRAPH".equals(action)) {
            validity.append("ANNOTATION_SNAPSHOT", ctx.currentFinalId(), "STALE",
                    "ADJUDICATION_CHANGED", decisionId, actor.userId());
        }
        // 任何结构变更清除图示已复核标记
        boolean graphConfirmed = "CONFIRM_GRAPH".equals(action);
        Materialized m = materialize(taskId, ctx, actor);
        repository.upsertDraft(taskId, ctx.activeSegId(), ctx.guideVersionId(), Json.write(m.payload()),
                graphConfirmed);
        return view(taskId, ctx, m);
    }

    @Transactional
    public AdjudicationDraftView confirmGraph(UUID taskId, String reason) {
        return decide(taskId, new DecisionInput("GRAPH", "GRAPH", null, null, null,
                "CONFIRM_GRAPH", reason == null ? "裁定者已复核最终论证图" : reason, null, null, null));
    }

    // ------------------------------------------------------------ 复核

    @Transactional
    public ReviewIssue createReview(UUID taskId, String objectRefJson, String question) {
        CurrentUser actor = requireAdjudicator(taskId);
        if (question == null || question.isBlank()) {
            throw ApiException.invalid("MISSING_QUESTION", "复核事项必须说明争议对象与问题");
        }
        ReviewIssue issue = new ReviewIssue(UUID.randomUUID(), taskId,
                objectRefJson == null ? "{}" : objectRefJson, question.trim(), "PENDING",
                null, null, null, actor.userId(), null, Instant.now());
        repository.insertReview(issue);
        return issue;
    }

    public List<ReviewIssue> listReviews(UUID taskId) {
        auth.requireTaskRead(taskId);
        return repository.reviews(taskId);
    }

    /** 未经真实专家确认不得伪造意见：意见、确认人与依据缺一不可。 */
    @Transactional
    public ReviewIssue recordReview(UUID issueId, String opinion, String confirmedPerson, String evidence) {
        ReviewIssue issue = repository.findReview(issueId)
                .orElseThrow(() -> ApiException.notFound("复核事项不存在"));
        requireAdjudicator(issue.taskId());
        if (issue.state().equals("RESOLVED")) {
            return issue;
        }
        if (opinion == null || opinion.isBlank() || confirmedPerson == null || confirmedPerson.isBlank()
                || evidence == null || evidence.isBlank()) {
            throw ApiException.unprocessable("REVIEW_INCOMPLETE",
                    "登记复核意见必须提供实际意见、确认人说明与依据");
        }
        repository.resolveReview(issueId, opinion.trim(), confirmedPerson.trim(), evidence.trim());
        return repository.findReview(issueId).orElseThrow(() -> ApiException.notFound("复核事项不存在"));
    }

    // ------------------------------------------------------------ 最终确认

    @Transactional
    public FinalizeResult finalizeTask(UUID taskId, long draftRevision, boolean graphConfirmed,
                                       UUID operationId) {
        CurrentUser actor = requireAdjudicator(taskId);
        taskLocks.lockTask(taskId);
        TaskContext ctx = taskContext.context(taskId);
        if (ctx.activeSegId() == null) {
            throw ApiException.conflict("NO_UNIFIED_SEGMENTATION", "任务尚未确认统一切割");
        }
        var draft = repository.draft(taskId)
                .orElseThrow(() -> ApiException.unprocessable("NO_ADJUDICATION_DRAFT", "尚无裁定草稿"));
        if (draft.revision() != draftRevision) {
            throw ApiException.stale("STALE_REVISION", "裁定草稿已更新，请重新加载", draft.revision());
        }
        if (!graphConfirmed || !draft.graphConfirmed()) {
            throw ApiException.conflict("GRAPH_NOT_CONFIRMED", "最终确认前必须复核并确认论证图");
        }
        if (repository.pendingReviews(taskId) > 0) {
            throw ApiException.conflict("PENDING_REVIEWS", "存在待专家复核事项，不能完成最终确认");
        }
        if ("FORMAL".equals(ctx.kind())) {
            int submitted = snapshots.countSubmittedAnnotators(taskId, ctx.activeSegId());
            List<UUID> annotators = taskMembers.activeAnnotatorIds(taskId);
            if (annotators.size() < 2 || submitted < 2) {
                throw ApiException.conflict("INSUFFICIENT_INDEPENDENT_SUBMISSIONS",
                        "正式任务需要至少两份不同账号的真实独立提交才能最终确认");
            }
        }

        Materialized m = materialize(taskId, ctx, actor);
        GuideRuleSet guide = guides.ruleSet(ctx.guideVersionId());
        Map<String, String> labels = new HashMap<>();
        for (var e : m.payload().elements()) {
            labels.put(e.segmentId(), e.labelCode());
        }
        ValidationResult validation = validator.validate(m.payload(), guide, labels, true, true);
        if (!validation.ok()) {
            throw ApiException.unprocessable("RELATION_INVALID",
                    "最终结构校验未通过：" + validation.errors().get(0).message(),
                    validation.errors().stream().map(ValidationResult.Issue::toDetails).toList());
        }
        List<String> unlabeled = new ArrayList<>();
        for (var s : segmentation.segments(ctx.activeSegId())) {
            String label = labels.get(s.id().toString());
            if (label == null || label.isBlank()) {
                unlabeled.add("P" + s.ordinal());
            }
        }
        if (!unlabeled.isEmpty()) {
            throw ApiException.unprocessable("INCOMPLETE_ANNOTATION",
                    "最终结果仍有未标注片段: " + String.join("、", unlabeled));
        }

        String requestHash = Hashes.sha256("finalize:" + taskId + ":" + draftRevision + ":"
                + ctx.activeSegId() + ":" + m.payloadJson());
        if (operationId != null) {
            var existing = receipts.find(actor.userId(), "TASK", taskId, operationId);
            if (!existing.isEmpty()) {
                if (!existing.get(0).requestHash().equals(requestHash)) {
                    throw ApiException.conflict("IDEMPOTENCY_CONFLICT", "同一操作键用于了不同载荷");
                }
                return new FinalizeResult(existing.get(0).resultId().toString(),
                        snapshots.find(taskId, existing.get(0).resultId())
                                .map(SnapshotRepository.SnapshotRow::contentHash).orElse(""),
                        m.decisionIds().size());
            }
        }

        UUID finalId = UUID.randomUUID();
        String contentHash = Hashes.sha256(m.payloadJson());
        snapshots.insertSnapshot(finalId, taskId, null, "FINAL", ctx.activeSegId(),
                ctx.guideVersionId(), contentHash, null);
        List<SnapshotReadPort.ElementItem> elements = new ArrayList<>();
        for (var e : m.payload().elements()) {
            elements.add(new SnapshotReadPort.ElementItem(e.segmentId(), e.labelCode(), e.propositionText()));
        }
        snapshots.insertNormalized(finalId, ctx.activeSegId(), ctx.guideVersionId(),
                elements, validation.normalized());
        for (UUID decisionId : m.decisionIds()) {
            repository.insertFinalMapping(finalId, decisionId);
        }
        validity.append("ANNOTATION_SNAPSHOT", finalId, "VALID", null, null, actor.userId());
        auditLog.record(actor.userId(), "FINAL_SNAPSHOT_CREATED", "ANNOTATION_SNAPSHOT", finalId,
                operationId, java.util.Map.of("decisions", m.decisionIds().size()));
        taskPointers.setFinalSnapshot(taskId, finalId);
        if (operationId != null) {
            receipts.insert(actor.userId(), "TASK", taskId, operationId, requestHash, finalId,
                    "ANNOTATION_SNAPSHOT");
        }
        return new FinalizeResult(finalId.toString(), contentHash, m.decisionIds().size());
    }

    // ------------------------------------------------------------ 端口

    @Override
    public int pendingReviewCount(UUID taskId) {
        return repository.pendingReviews(taskId);
    }

    @Override
    public boolean finalExists(UUID taskId) {
        return snapshots.existsFinal(taskId);
    }

    // ------------------------------------------------------------ 物化

    private record Materialized(ArgumentPayload payload, String payloadJson, Map<String, String> elementSources,
                                List<UUID> decisionIds, boolean graphConfirmed) {
    }

    private record RelationPreview(String canonicalKey, ArgumentPayload.RelationNodeInput node) {
    }

    private Materialized materialize(UUID taskId, TaskContext ctx, CurrentUser actor) {
        GuideRuleSet guide = guides.ruleSet(ctx.guideVersionId());
        List<AdjudicationDecision> decisions = repository.decisions(taskId);
        Set<UUID> revoked = new HashSet<>();
        Map<String, AdjudicationDecision> elementDecisions = new LinkedHashMap<>();
        Map<String, AdjudicationDecision> relationDecisions = new LinkedHashMap<>();
        boolean graphConfirmed = false;

        for (AdjudicationDecision d : decisions) {
            if (d.revoke()) {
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
                SnapshotReadPort.SnapshotView source = snapshots.load(taskId, d.sourceSnapshotId());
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
            if ("ADOPT".equals(d.action())) {
                SnapshotReadPort.SnapshotView source = snapshots.load(taskId, d.sourceSnapshotId());
                Map<String, SnapshotReadPort.RelationItem> byId = new HashMap<>();
                for (var n : source.relationNodes()) {
                    byId.put(n.nodeId(), n);
                }
                String rootId = copySubtree(d.sourceItemId(), byId, d.id(), nodes);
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
            // 依赖无法解析时保留草稿但不进入根列表；最终确认会被结构校验阻断
            roots.addAll(List.of());
        }

        ArgumentPayload payload = new ArgumentPayload(ArgumentPayload.currentSchemaVersion(),
                new ArrayList<>(elements.values()), new ArrayList<>(nodes.values()), roots);
        return new Materialized(payload, Json.write(payload), sources, decisionIds, graphConfirmed);
    }

    private String copySubtree(String sourceNodeId, Map<String, SnapshotReadPort.RelationItem> byId,
                               UUID decisionId, Map<String, ArgumentPayload.RelationNodeInput> out) {
        if (!byId.containsKey(sourceNodeId)) {
            return null;
        }
        UUID newId = UUID.nameUUIDFromBytes((decisionId + ":" + sourceNodeId).getBytes(StandardCharsets.UTF_8));
        String id = newId.toString();
        if (out.containsKey(id)) {
            return id;
        }
        SnapshotReadPort.RelationItem item = byId.get(sourceNodeId);
        List<ArgumentPayload.ArgInput> args = new ArrayList<>();
        for (var arg : item.args()) {
            if (arg.relationRef()) {
                String child = copySubtree(arg.segmentOrRelationId(), byId, decisionId, out);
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

    private RelationPreview relationFromJson(JsonNode value, GuideRuleSet guide) {
        if (value == null || !value.hasNonNull("kind")) {
            return null;
        }
        String kind = value.get("kind").asText();
        if (com.nju.lawarg.argument.domain.RelationKind.parse(kind).isEmpty()) {
            return null;
        }
        List<ArgumentPayload.ArgInput> args = new ArrayList<>();
        int index = 0;
        for (JsonNode arg : value.path("args")) {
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
            parts.add(a.segmentId() != null ? "P:" + a.segmentId() : "R:" + a.relationId());
        }
        boolean ordered = com.nju.lawarg.argument.domain.RelationKind.parse(kind)
                .map(com.nju.lawarg.argument.domain.RelationKind::ordered).orElse(true);
        List<String> effective = ordered ? parts : new ArrayList<>(new java.util.TreeSet<>(parts));
        return kind + "(" + String.join(",", effective) + ")";
    }

    private static String canonicalOf(SnapshotReadPort.SnapshotView snapshot,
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

    // ------------------------------------------------------------ 视图

    private AdjudicationDraftView view(UUID taskId, TaskContext ctx, Materialized m) {
        GuideRuleSet guide = guides.ruleSet(ctx.guideVersionId());
        var segments = segmentation.segments(ctx.activeSegId());
        Map<String, Integer> ordinalBySegment = new HashMap<>();
        for (var s : segments) {
            ordinalBySegment.put(s.id().toString(), s.ordinal());
        }
        java.util.function.Function<String, String> labeler = id -> {
            Integer o = ordinalBySegment.get(id);
            return o == null ? "?" : "P" + o;
        };
        Map<String, String> labels = new HashMap<>();
        for (var e : m.payload().elements()) {
            labels.put(e.segmentId(), e.labelCode());
        }
        ValidationResult result = validator.validate(m.payload(), guide, labels, true, false);
        NormalizedRelations relations = result.normalized();
        GraphView graph = projector.project(relations, labeler, ordinalBySegment::get);
        List<String> expressions = formatter.formatRoots(relations, labeler);

        List<AdjudicationDraftView.SubmissionColumn> submissions = new ArrayList<>();
        for (var s : annotations.personalSnapshots(taskId, ctx.activeSegId())) {
            Map<String, String> subLabels = new LinkedHashMap<>();
            for (var e : s.elements()) {
                subLabels.put(e.segmentId(), e.labelCode());
            }
            String name = s.ownerId() == null ? "未知"
                    : users.find(s.ownerId()).map(UserDirectoryPort.UserSummary::displayName).orElse("未知");
            submissions.add(new AdjudicationDraftView.SubmissionColumn(s.snapshotId().toString(),
                    String.valueOf(s.ownerId()), name, s.submittedAt().toString(), s.contentHash(),
                    subLabels, expressionsOf(s, labeler, guide), s.roots(), s.valid()));
        }

        List<AdjudicationDraftView.DecisionView> decisionViews = new ArrayList<>();
        for (AdjudicationDecision d : repository.decisions(taskId)) {
            String decider = users.find(d.decidedBy()).map(UserDirectoryPort.UserSummary::displayName)
                    .orElse("未知");
            decisionViews.add(new AdjudicationDraftView.DecisionView(d.id().toString(), d.targetKind(),
                    d.targetKey(), d.action(), String.valueOf(d.sourceSnapshotId()),
                    d.sourceItemId(), d.decidedValue(), d.reason(), decider,
                    d.createdAt().toString(), String.valueOf(d.previousDecisionId())));
        }

        var draft = repository.draft(taskId).orElse(null);
        String draftValidity = draft == null ? "VALID"
                : validity.current("ADJUDICATION_DRAFT", draft.id());

        return new AdjudicationDraftView(ctx.activeSegId().toString(), ctx.guideVersionId().toString(),
                draft == null ? 0 : draft.revision(), draft != null && draft.graphConfirmed(),
                m.payload().elements(), m.payload().relationNodes(), m.payload().roots(),
                expressions, graph, result.warnings(), m.elementSources(), decisionViews,
                submissions, repository.pendingReviews(taskId), draftValidity, ctx.revision());
    }

    private List<String> expressionsOf(SnapshotReadPort.SnapshotView snapshot,
                                       java.util.function.Function<String, String> labeler,
                                       GuideRuleSet guide) {
        ArgumentPayload payload = new ArgumentPayload(ArgumentPayload.currentSchemaVersion(),
                snapshot.elements().stream()
                        .map(e -> new ArgumentPayload.ElementInput(e.segmentId(), e.labelCode(),
                                e.propositionText())).toList(),
                snapshot.relationNodes().stream()
                        .map(n -> new ArgumentPayload.RelationNodeInput(n.nodeId(), n.kind(),
                                n.args().stream().map(a -> new ArgumentPayload.ArgInput(
                                        a.relationRef() ? null : a.segmentOrRelationId(),
                                        a.relationRef() ? a.segmentOrRelationId() : null)).toList()))
                        .toList(),
                snapshot.roots());
        Map<String, String> labels = new HashMap<>();
        for (var e : snapshot.elements()) {
            labels.put(e.segmentId(), e.labelCode());
        }
        ValidationResult result = validator.validate(payload, guide, labels, true, false);
        return formatter.formatRoots(result.normalized(), labeler);
    }

    /** 撤销入口需要先定位决定所属任务；授权在 decide 内再次校验。 */
    public AdjudicationDecision findDecisionForRevoke(UUID decisionId) {
        AdjudicationDecision decision = repository.findDecision(decisionId)
                .orElseThrow(() -> ApiException.notFound("决定不存在"));
        auth.requireTaskAdjudicator(decision.taskId());
        return decision;
    }

    private CurrentUser requireAdjudicator(UUID taskId) {
        auth.requireTaskAdjudicator(taskId);
        return CurrentUserHolder.require();
    }
}
