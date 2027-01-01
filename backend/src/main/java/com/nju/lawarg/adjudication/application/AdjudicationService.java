package com.nju.lawarg.adjudication.application;

import com.nju.lawarg.common.ErrorCodes;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.adjudication.domain.AdjudicationDecision;
import com.nju.lawarg.adjudication.domain.ReviewIssue;
import com.nju.lawarg.adjudication.infrastructure.AdjudicationRepository;
import com.nju.lawarg.adjudication.infrastructure.ComparisonRoundRepository;
import com.nju.lawarg.adjudication.infrastructure.ComparisonRoundRepository.Member;
import com.nju.lawarg.adjudication.infrastructure.ComparisonRoundRepository.Round;
import com.nju.lawarg.adjudication.application.AdjudicationDraftView.RelationSource;
import com.nju.lawarg.adjudication.application.AdjudicationDraftView.RelationTarget;
import com.nju.lawarg.adjudication.application.AdjudicationDraftView.BaseFinalRoot;
import com.nju.lawarg.annotation.application.AnnotationService;
import com.nju.lawarg.annotation.application.SegmentationService;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.argument.application.DifferenceEngine;
import com.nju.lawarg.argument.application.ExpressionFormatter;
import com.nju.lawarg.argument.application.RelationValidator;
import com.nju.lawarg.argument.application.RelationKeys;
import com.nju.lawarg.argument.application.ValidationResult;
import com.nju.lawarg.argument.domain.ArgumentPayload;
import com.nju.lawarg.argument.domain.NormalizedRelations;
import com.nju.lawarg.argument.graph.GraphProjector;
import com.nju.lawarg.argument.graph.GraphView;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.CodePoints;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.common.Json;
import com.nju.lawarg.common.port.ReviewProgressPort;
import com.nju.lawarg.common.port.SnapshotReadPort;
import com.nju.lawarg.common.port.TaskContext;
import com.nju.lawarg.common.port.TaskContextPort;
import com.nju.lawarg.common.port.TaskPointerPort;
import com.nju.lawarg.common.port.UserDirectoryPort;
import com.nju.lawarg.guide.application.GuideService;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.application.CurrentUserHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class AdjudicationService implements ReviewProgressPort {

    private final AdjudicationMaterializer materializer;

    public record ComparisonResult(String segVersionId, List<SubmissionInfo> submissions,
                                   List<PairDiff> differences, UUID comparisonRoundId) {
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
    private final ComparisonRoundRepository rounds;
    private final TaskPointerPort taskPointers;
    private final GuideService guides;
    private final SegmentationService segmentation;
    private final AnnotationService annotations;
    private final AdjudicationRepository repository;
    private final RelationValidator validator;
    private final ExpressionFormatter formatter;
    private final GraphProjector projector;
    private final DifferenceEngine differenceEngine;
    private final UserDirectoryPort users;
    private final OperationReceipts receipts;
    private final com.nju.lawarg.common.port.TaskLockPort taskLocks;
    private final com.nju.lawarg.common.AuditLog auditLog;

    public AdjudicationService(AuthorizationPolicy auth, TaskContextPort taskContext, ComparisonRoundRepository rounds,
                               TaskPointerPort taskPointers, GuideService guides,
                               SegmentationService segmentation, AnnotationService annotations,
                               AdjudicationRepository repository, RelationValidator validator,
                               ExpressionFormatter formatter, GraphProjector projector,
                               DifferenceEngine differenceEngine, UserDirectoryPort users,
                               OperationReceipts receipts,
                               com.nju.lawarg.common.port.TaskLockPort taskLocks,
                               com.nju.lawarg.common.AuditLog auditLog, AdjudicationMaterializer materializer) {
        this.materializer = materializer;
        this.auth = auth;
        this.taskContext = taskContext;
        this.rounds = rounds;
        this.taskPointers = taskPointers;
        this.guides = guides;
        this.segmentation = segmentation;
        this.annotations = annotations;
        this.repository = repository;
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

    @Transactional
    public ComparisonResult compare(UUID taskId, List<UUID> snapshotIds, UUID expectedSegVersionId) {
        auth.requireTaskAdjudicator(taskId);
        taskLocks.lockTask(taskId);
        auth.requireTaskAdjudicator(taskId);
        TaskContext ctx = taskContext.context(taskId);
        if (ctx.activeSegId() == null) {
            throw ApiException.conflict(ErrorCodes.NO_UNIFIED_SEGMENTATION, "任务尚未确认统一切割");
        }
        if (expectedSegVersionId != null && !expectedSegVersionId.equals(ctx.activeSegId())) {
            throw ApiException.conflict(ErrorCodes.STALE_INPUT, "统一切割已更新，请按当前版本重新比较");
        }
        List<SnapshotReadPort.SnapshotView> views = new ArrayList<>();
        UUID comparisonRoundId = null;
        if (snapshotIds == null || snapshotIds.isEmpty()) {
            if (ComparisonRoundService.formal(ctx)) {
                Round round = rounds.current(taskId);
                if (round != null) {
                    comparisonRoundId = round.id();
                    var members = requireValidRound(ctx, round);
                    members.forEach(member -> views.add(annotations.load(taskId, member.snapshotId())));
                }
            } else {
                Map<UUID, SnapshotReadPort.SnapshotView> latestValidByOwner = new LinkedHashMap<>();
                for (var candidate : annotations.personalSnapshots(taskId, ctx.activeSegId())) {
                    if (candidate.valid() && candidate.ownerId() != null) {
                        latestValidByOwner.put(candidate.ownerId(), candidate);
                    }
                }
                views.addAll(latestValidByOwner.values());
            }
        } else {
            for (UUID id : new LinkedHashSet<>(snapshotIds)) {
                SnapshotReadPort.SnapshotView view = annotations.load(taskId, id);
                if (!"PERSONAL".equals(view.sourceKind()) && !isDemoPreparation(ctx, view)) {
                    throw ApiException.unprocessable(ErrorCodes.NOT_A_SUBMISSION, "只能比较个人独立提交");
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
                        annotations.boundaryEnds(a.segVersionId()), annotations.boundaryEnds(b.segVersionId()));
                diffs.add(new PairDiff(a.snapshotId().toString(), b.snapshotId().toString(), report));
            }
        }
        return new ComparisonResult(ctx.activeSegId().toString(), infos, diffs, comparisonRoundId);
    }

    // ------------------------------------------------------------ 裁定草稿

    public record DraftRead(AdjudicationDraftView workspace, boolean initialized, UUID guideVersionId,
                            long taskRevision) {}

    @Transactional
    public DraftRead getDraft(UUID taskId) {
        requireAdjudicator(taskId);
        // The response's graph, context and revision must describe one reviewed state.
        taskLocks.lockTask(taskId);
        auth.requireTaskAdjudicator(taskId);
        TaskContext ctx = taskContext.context(taskId);
        if (ctx.activeSegId() == null) {
            return new DraftRead(null, false, ctx.guideVersionId(), ctx.revision());
        }
        boolean initialized = repository.draft(taskId).isPresent();
        Round round = rounds.current(taskId);
        boolean blocked = round != null && rounds.members(round.id()).stream().anyMatch(member -> !member.valid());
        try {
            var materialized = blocked || (ComparisonRoundService.formal(ctx) && round == null)
                    ? materializer.empty() : materializer.materialize(taskId, ctx, roundId(round));
            return new DraftRead(view(taskId, ctx, round, blocked, materialized), initialized,
                    ctx.guideVersionId(), ctx.revision());
        } catch (ApiException ex) {
            if (!"COMPARISON_BASE_SOURCE_INVALID".equals(ex.code())) {
                throw ex;
            }
            return new DraftRead(view(taskId, ctx, round, true, materializer.empty()), initialized,
                    ctx.guideVersionId(), ctx.revision());
        }
    }

    @Transactional
    public AdjudicationDraftView decide(UUID taskId, DecisionInput input) {
        CurrentUser actor = requireAdjudicator(taskId);
        taskLocks.lockTask(taskId);
        auth.requireTaskAdjudicator(taskId);
        boolean graphConfirmation = "CONFIRM_GRAPH".equalsIgnoreCase(input.action());
        String receiptScope = graphConfirmation ? "GRAPH_CONFIRM" : "TASK";
        String decisionHash = input.operationId() == null ? null : Hashes.sha256("decision:" + Json.write(input));
        if (input.operationId() != null) {
            var existing = receipts.find(new OperationReceipts.Key(actor.userId(), receiptScope, taskId, input.operationId()));
            if (existing.isEmpty() && graphConfirmation) {
                var legacyKey = new OperationReceipts.Key(actor.userId(), "TASK", taskId, input.operationId());
                existing = receipts.find(legacyKey).filter(receipt -> "ADJUDICATION_DECISION".equals(receipt.resultKind())
                        && repository.findDecision(receipt.resultId())
                        .map(decision -> "CONFIRM_GRAPH".equals(decision.action())).orElse(false));
            }
            if (existing.isPresent()) {
                var receipt = existing.get();
                if (!decisionHash.equals(receipt.requestHash()) || receipt.responseBody() == null) {
                    throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "同一操作键用于了不同载荷");
                }
                return Json.read(receipt.responseBody(), AdjudicationDraftView.class);
            }
        }
        TaskContext ctx = taskContext.context(taskId);
        if (ctx.activeSegId() == null) {
            throw ApiException.conflict(ErrorCodes.NO_UNIFIED_SEGMENTATION, "任务尚未确认统一切割");
        }
        var draft = repository.draft(taskId).orElse(null);
        long currentRevision = draft == null ? 0 : draft.revision();
        if (graphConfirmation && input.expectedRevision() == null) {
            throw ApiException.invalid(ErrorCodes.MISSING_REVISION, "图示确认必须携带实际审阅的草稿修订号");
        }
        if (input.expectedRevision() != null && input.expectedRevision() != currentRevision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "裁定草稿已在其他终端更新，请重新加载", currentRevision);
        }
        if (!"REVOKE".equalsIgnoreCase(input.action()) && input.expectedSegVersionId() == null) {
            throw ApiException.unprocessable(ErrorCodes.MISSING_SOURCE, "请提供实际审阅的切割版本");
        }
        if (input.expectedSegVersionId() != null && !ctx.activeSegId().equals(input.expectedSegVersionId())) {
            throw ApiException.conflict(ErrorCodes.STALE_SEGMENTATION, "裁定基于旧切割版本，请重新加载当前依据");
        }
        String action = input.action() == null ? "" : input.action().toUpperCase(java.util.Locale.ROOT);
        boolean usesSource = Set.of("ADOPT", "EXCLUDE", "KEEP_CURRENT").contains(action);
        if (!usesSource && (input.sourceSnapshotId() != null || input.sourceItemId() != null)) {
            throw ApiException.unprocessable("UNEXPECTED_DECISION_SOURCE", "此裁定动作不能指定来源快照或来源项");
        }
        if (!"REVOKE".equals(action) && input.previousDecisionId() != null) {
            throw ApiException.unprocessable("UNEXPECTED_PREVIOUS_DECISION", "只有撤销动作可以引用前序决定");
        }
        if (usesSource && input.sourceSnapshotId() != null && annotations.snapshotHeader(taskId, input.sourceSnapshotId()).isEmpty()) {
            throw ApiException.notFound("提交不存在或不可访问");
        }
        Round round = rounds.current(taskId);
        List<Member> roundMembers = requireValidRound(ctx, round);
        if (input.expectedComparisonRoundId() != null && !input.expectedComparisonRoundId().equals(roundId(round))) {
            throw ApiException.conflict("STALE_COMPARISON_ROUND", "裁定依据的比较轮已更换，请重新加载");
        }
        if (round != null && input.expectedComparisonRoundId() == null && input.expectedRevision() == null) {
            throw ApiException.invalid(ErrorCodes.MISSING_REVISION, "请携带实际审阅的裁定草稿修订号或比较轮");
        }
        GuideRuleSet guide = guides.ruleSet(ctx.guideVersionId());
        Map<String, Integer> ordinals = new HashMap<>();
        for (var s : segmentation.segments(ctx.activeSegId())) {
            ordinals.put(s.id().toString(), s.ordinal());
        }
        Set<String> segments = ordinals.keySet();

        String targetKind = input.targetKind() == null ? "" : input.targetKind().toUpperCase(java.util.Locale.ROOT);
        String targetKey;
        String sourceItemId = input.sourceItemId();
        UUID sourceSnapshotId = input.sourceSnapshotId();
        String decidedValue = null;

        switch (action) {
            case "ADOPT", "EXCLUDE", "KEEP_CURRENT" -> {
                if (sourceSnapshotId == null || sourceItemId == null) {
                    throw ApiException.invalid(ErrorCodes.MISSING_SOURCE, "关系处理及采纳必须引用真实来源快照与来源项");
                }
                UUID requestedSource = sourceSnapshotId;
                if (!"ADOPT".equals(action) && !"RELATION".equals(targetKind)) {
                    throw ApiException.invalid(ErrorCodes.INVALID_TARGET_KIND, "明确不采纳和保留当前结构只支持关系根");
                }
                boolean keep = "KEEP_CURRENT".equals(action);
                if (keep) {
                    if (round == null || !requestedSource.equals(round.baseFinalSnapshotId())) {
                        throw ApiException.conflict("NO_COMPARISON_BASE_FINAL", "本轮没有可用于保留结构的基准最终成果");
                    }
                } else if (round != null && roundMembers.stream().noneMatch(member -> member.snapshotId().equals(requestedSource))) {
                    throw ApiException.conflict("SOURCE_OUTSIDE_COMPARISON_ROUND", "提交不是本轮已冻结的来源");
                } else if (round == null && "EXCLUDE".equals(action)) {
                    throw ApiException.conflict("NO_COMPARISON_ROUND", "明确不采纳须基于已冻结的比较轮");
                }

                SnapshotReadPort.SnapshotView source = annotations.load(taskId, requestedSource);
                String expectedKind = keep ? "FINAL" : "PERSONAL";
                if (!expectedKind.equals(source.sourceKind()) && (keep || !isDemoPreparation(ctx, source))) {
                    throw ApiException.unprocessable(ErrorCodes.NOT_A_SUBMISSION, "裁定来源类型不符合本次操作");
                }
                if (!source.segVersionId().equals(ctx.activeSegId()) || !source.guideVersionId().equals(ctx.guideVersionId())) {
                    throw ApiException.conflict(ErrorCodes.STALE_INPUT, "来源提交拘束于其他切割或指南版本");
                }
                if (!keep && !source.valid()) {
                    throw ApiException.conflict(ErrorCodes.STALE_INPUT, "来源提交已失效");
                }
                if ("ELEMENT".equals(targetKind)) {
                    String segId = input.targetKey() == null ? sourceItemId : input.targetKey();
                    if (!segments.contains(segId)) {
                        throw ApiException.unprocessable(ErrorCodes.UNKNOWN_SEGMENT, "目标片段不属于当前统一切割");
                    }
                    if (!segId.equals(sourceItemId)) {
                        throw ApiException.unprocessable("ELEMENT_TARGET_MISMATCH", "采纳要素的目标片段与来源片段不一致");
                    }
                    boolean found = source.elements().stream()
                            .anyMatch(e -> e.segmentId().equals(segId));
                    if (!found) {
                        throw ApiException.unprocessable(ErrorCodes.SOURCE_ITEM_MISSING, "来源提交中没有该片段的标注");
                    }
                    targetKey = segId;
                } else if ("RELATION".equals(targetKind)) {
                    final String itemId = sourceItemId;
                    var keys = RelationKeys.of(source);
                    targetKey = canonicalRoot(source, keys, itemId);
                    if (input.targetKey() != null && !input.targetKey().equals(targetKey)
                            && !input.targetKey().equals(keys.original().get(itemId))
                            || !"ADOPT".equals(action) && input.targetKey() == null) {
                        throw ApiException.unprocessable("RELATION_TARGET_MISMATCH", "关系目标与真实来源的根结构不一致");
                    }
                    if (keep) {
                        decidedValue = Json.write(AdjudicationMaterializer.freezeSubtree(source, itemId));
                    }
                } else {
                    throw ApiException.invalid(ErrorCodes.INVALID_TARGET_KIND, "采纳只支持 ELEMENT 或 RELATION");
                }
            }
            case "RELABEL" -> {
                if (input.newValue() == null || input.newValue().isNull()) {
                    throw ApiException.unprocessable(ErrorCodes.MISSING_VALUE, "重标必须给出新值");
                }
                decidedValue = Json.write(input.newValue());
                if ("ELEMENT".equals(targetKind)) {
                    targetKey = input.targetKey();
                    if (targetKey == null || !segments.contains(targetKey)) {
                        throw ApiException.unprocessable(ErrorCodes.UNKNOWN_SEGMENT, "目标片段不属于当前统一切割");
                    }
                    String label = input.newValue().path("labelCode").asText("");
                    if (!guide.hasLabel(label)) {
                        throw ApiException.unprocessable(ErrorCodes.UNKNOWN_LABEL, "未知标签: " + label);
                    }
                } else if ("RELATION".equals(targetKind)) {
                    var preview = materializer.relationFromJson(input.newValue());
                    if (preview == null) {
                        throw ApiException.unprocessable(ErrorCodes.RELATION_INVALID, "重标的关系结构不合法");
                    }
                    var relabel = materializer.validateRelabel(preview, taskId, ctx, roundId(round), ordinals, validator);
                    targetKey = relabel.canonicalKey();
                    decidedValue = Json.write(relabel.node());
                } else {
                    throw ApiException.invalid(ErrorCodes.INVALID_TARGET_KIND, "重标只支持 ELEMENT 或 RELATION");
                }
            }
            case "REVOKE" -> {
                if (input.previousDecisionId() == null) {
                    throw ApiException.invalid(ErrorCodes.MISSING_PREVIOUS, "撤销必须引用前序决定");
                }
                AdjudicationDecision previous = repository.findDecision(input.previousDecisionId())
                        .orElseThrow(() -> ApiException.notFound("前序决定不存在"));
                if (!previous.taskId().equals(taskId)) {
                    throw ApiException.unprocessable(ErrorCodes.CROSS_TASK, "前序决定不属于本任务");
                }
                if (!previous.segVersionId().equals(ctx.activeSegId())
                        || !Objects.equals(previous.comparisonRoundId(), roundId(round))) {
                    throw ApiException.conflict(ErrorCodes.STALE_INPUT, "只能撤销本轮及当前切割的决定");
                }
                if (previous.revoke()) {
                    throw ApiException.unprocessable(ErrorCodes.INVALID_ACTION, "无法撤销撤销记录");
                }
                targetKind = previous.targetKind();
                targetKey = previous.targetKey();
            }
            case "CONFIRM_GRAPH" -> {
                targetKind = "GRAPH";
                targetKey = "GRAPH";
            }
            default -> throw ApiException.invalid(ErrorCodes.INVALID_ACTION,
                    "不支持该裁定动作");
        }

        if (CodePoints.isBlank(input.reason())) {
            throw ApiException.unprocessable(ErrorCodes.MISSING_REASON, "裁定决定必须说明理由");
        }

        UUID decisionId = UUID.randomUUID();
        AdjudicationDecision decision = new AdjudicationDecision(decisionId, taskId, ctx.activeSegId(),
                targetKind, targetKey, sourceSnapshotId, sourceItemId, decidedValue, action,
                input.reason().trim(), actor.userId(), input.previousDecisionId(), Instant.now(), roundId(round));
        repository.insertDecision(decision);

        // 结构变更使原最终成果退出当前有效状态，但保留其正文与来源
        UUID activeResult = currentPreparedResult(ctx);
        if (activeResult != null && !"CONFIRM_GRAPH".equals(action)) {
            annotations.recordValidity("ANNOTATION_SNAPSHOT", activeResult, "STALE",
                    "ADJUDICATION_CHANGED", decisionId, actor.userId());
            if ("DEMO".equals(ctx.kind())) {
                taskPointers.setDemoPreparation(taskId, null, null);
            } else {
                taskPointers.setFinalSnapshot(taskId, null);
            }
        }
        // 任何结构变更清除图示已复核标记
        boolean graphConfirmed = "CONFIRM_GRAPH".equals(action);
        AdjudicationMaterializer.Materialized m = materializer.materialize(taskId, ctx, roundId(round));
        repository.upsertDraft(taskId, ctx.activeSegId(), ctx.guideVersionId(), Json.write(m.payload()),
                graphConfirmed, roundId(round));
        var result = view(taskId, taskContext.context(taskId), round, false, m);
        if (input.operationId() != null) {
            receipts.insert(actor.userId(), receiptScope, taskId, input.operationId(), decisionHash, decisionId,
                    "ADJUDICATION_DECISION", Json.write(result));
        }
        return result;
    }

    @Transactional
    public AdjudicationDraftView confirmGraph(UUID taskId, String reason, long expectedRevision, UUID operationId,
                                              UUID expectedSegVersionId, UUID expectedComparisonRoundId) {
        return decide(taskId, new DecisionInput("GRAPH", "GRAPH", null, null, null,
                "CONFIRM_GRAPH", reason == null ? "裁定者已复核最终论证图" : reason, null,
                expectedRevision, operationId, expectedSegVersionId, expectedComparisonRoundId));
    }

    // ------------------------------------------------------------ 复核

    @Transactional
    public ReviewIssue createReview(UUID taskId, String objectRefJson, String question,
                                    UUID expectedSegVersionId, UUID operationId) {
        CurrentUser actor = requireAdjudicator(taskId);
        taskLocks.lockTask(taskId);
        auth.requireTaskAdjudicator(taskId);
        String hash = Hashes.sha256("review:" + Json.write(new Object[] { objectRefJson, question, expectedSegVersionId }));
        var previous = replayReview(actor.userId(), taskId, operationId, hash);
        if (previous != null) {
            return previous;
        }
        TaskContext context = taskContext.context(taskId);
        if (expectedSegVersionId == null) {
            throw ApiException.unprocessable(ErrorCodes.MISSING_SOURCE, "请提供实际审阅的切割版本");
        }
        if (!expectedSegVersionId.equals(context.activeSegId())) {
            throw ApiException.conflict(ErrorCodes.STALE_SEGMENTATION, "复核事项需要基于已确认的当前切割");
        }
        if (CodePoints.isBlank(question)) {
            throw ApiException.unprocessable(ErrorCodes.MISSING_QUESTION, "复核事项必须说明争议对象与问题");
        }
        ReviewIssue issue = new ReviewIssue(UUID.randomUUID(), taskId,
                objectRefJson == null ? "{}" : objectRefJson, question.trim(), "PENDING",
                null, null, null, actor.userId(), null, Instant.now(), 0, context.activeSegId(), false);
        repository.insertReview(issue);
        recordReviewReceipt(actor.userId(), issue, operationId, hash);
        return issue;
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public com.nju.lawarg.common.PageView<ReviewIssue> listReviews(UUID taskId, String state, UUID segVersionId,
                                                                 com.nju.lawarg.common.PageRequest page) {
        auth.requireTaskAdjudicator(taskId);
        if (state != null && !Set.of("PENDING", "RESOLVED").contains(state)) {
            throw ApiException.unprocessable("INVALID_REVIEW_FILTER", "复核状态须为 PENDING 或 RESOLVED");
        }
        return repository.reviewPage(taskId, state, segVersionId, page);
    }

    /** 未经真实专家确认不得伪造意见：意见、确认人与依据缺一不可。 */
    @Transactional
    public ReviewIssue recordReview(UUID issueId, String opinion, String confirmedPerson, String evidence,
                                    Long expectedRevision, UUID operationId) {
        var before = repository.findReview(issueId).orElseThrow(() -> ApiException.notFound("复核事项不存在"));
        UUID taskId = before.taskId();
        CurrentUser actor = requireAdjudicator(taskId);
        taskLocks.lockTask(taskId);
        auth.requireTaskAdjudicator(taskId);
        String hash = Hashes.sha256("opinion:" + Json.write(new Object[] {
                issueId, opinion, confirmedPerson, evidence, expectedRevision }));
        var previous = replayReview(actor.userId(), taskId, operationId, hash);
        if (previous != null) {
            return previous;
        }
        var issue = repository.findReview(issueId).orElseThrow(() -> ApiException.notFound("复核事项不存在"));
        if (issue.historical()) {
            throw ApiException.conflict(ErrorCodes.STALE_SEGMENTATION, "历史复核事项仅供查阅");
        }
        if (expectedRevision != null && expectedRevision != issue.revision()) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "复核事项已更新", issue.revision());
        }
        if ("RESOLVED".equals(issue.state())) {
            if (operationId != null) {
                throw ApiException.conflict("REVIEW_ALREADY_RESOLVED", "该事项已有确认意见");
            }
            return issue;
        }
        if (CodePoints.isBlank(opinion) || CodePoints.isBlank(confirmedPerson) || CodePoints.isBlank(evidence)) {
            throw ApiException.unprocessable(ErrorCodes.REVIEW_INCOMPLETE,
                    "登记复核意见必须提供实际意见、确认人说明与依据");
        }
        repository.resolveReview(issueId, opinion.trim(), confirmedPerson.trim(), evidence.trim());
        var result = repository.findReview(issueId).orElseThrow(() -> ApiException.notFound("复核事项不存在"));
        recordReviewReceipt(actor.userId(), result, operationId, hash);
        return result;
    }

    private ReviewIssue replayReview(UUID actor, UUID taskId, UUID operationId, String hash) {
        if (operationId == null) {
            return null;
        }
        var existing = receipts.find(actor, "TASK", taskId, operationId);
        if (existing.isEmpty()) {
            return null;
        }
        var receipt = existing.getFirst();
        if (!hash.equals(receipt.requestHash()) || receipt.responseBody() == null) {
            throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "同一操作键用于了不同载荷");
        }
        return Json.read(receipt.responseBody(), ReviewIssue.class);
    }

    private void recordReviewReceipt(UUID actor, ReviewIssue issue, UUID operationId, String hash) {
        if (operationId != null) {
            receipts.insert(actor, "TASK", issue.taskId(), operationId, hash, issue.id(), "REVIEW_ISSUE", Json.write(issue));
        }
    }

    // ------------------------------------------------------------ 最终确认

    @Transactional
    public FinalizeResult finalizeTask(UUID taskId, long draftRevision, boolean graphConfirmed,
                                       UUID operationId, UUID expectedSegVersionId, UUID expectedRoundId) {
        CurrentUser actor = requireAdjudicator(taskId);
        taskLocks.lockTask(taskId);
        auth.requireTaskAdjudicator(taskId);
        String requestHash = Hashes.sha256("finalize:" + taskId + ":" + draftRevision + ":" + graphConfirmed
                + ":" + expectedSegVersionId + ":" + expectedRoundId);
        if (operationId != null) {
            var existing = receipts.find(actor.userId(), "TASK", taskId, operationId);
            if (!existing.isEmpty()) {
                var receipt = existing.getFirst();
                if (receipt.responseBody() == null) {
                    return replayLegacyFinal(taskId, draftRevision, graphConfirmed, receipt);
                }
                if (!receipt.requestHash().equals(requestHash)) {
                    throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "同一操作键用于了不同载荷");
                }
                return Json.read(receipt.responseBody(), FinalizeResult.class);
            }
        }
        TaskContext ctx = taskContext.context(taskId);
        if (ctx.activeSegId() == null) {
            throw ApiException.conflict(ErrorCodes.NO_UNIFIED_SEGMENTATION, "任务尚未确认统一切割");
        }
        Round round = rounds.current(taskId);
        List<Member> roundMembers = requireValidRound(ctx, round);
        if (expectedRoundId != null && !expectedRoundId.equals(roundId(round))) {
            throw ApiException.conflict("STALE_COMPARISON_ROUND", "最终确认依据的比较轮已更换");
        }
        if (expectedSegVersionId == null) {
            throw ApiException.unprocessable(ErrorCodes.MISSING_SOURCE, "请提供实际审阅的切割版本");
        }
        if (!expectedSegVersionId.equals(ctx.activeSegId())) {
            throw ApiException.conflict(ErrorCodes.STALE_SEGMENTATION, "最终确认依据的切割已更换");
        }
        var draft = repository.draft(taskId)
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.NO_ADJUDICATION_DRAFT, "尚无裁定草稿"));
        if (draft.revision() != draftRevision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "裁定草稿已更新，请重新加载", draft.revision());
        }
        if (!graphConfirmed || !draft.graphConfirmed() || !Objects.equals(draft.comparisonRoundId(), roundId(round))) {
            throw ApiException.conflict(ErrorCodes.GRAPH_NOT_CONFIRMED, "最终确认前必须复核并确认论证图");
        }
        if (repository.pendingReviews(taskId) > 0) {
            throw ApiException.conflict(ErrorCodes.PENDING_REVIEWS, "存在待专家复核事项，不能完成最终确认");
        }
        AdjudicationMaterializer.Materialized m = materializer.materialize(taskId, ctx, roundId(round));
        GuideRuleSet guide = guides.ruleSet(ctx.guideVersionId());
        Map<String, String> labels = new HashMap<>();
        for (var e : m.payload().elements()) {
            labels.put(e.segmentId(), e.labelCode());
        }
        ValidationResult validation = validator.validate(m.payload(), guide, labels, true, true);
        if (!validation.ok()) {
            throw ApiException.unprocessable(ErrorCodes.RELATION_INVALID,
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
            throw ApiException.unprocessable(ErrorCodes.INCOMPLETE_ANNOTATION,
                    "最终结果仍有未标注片段: " + String.join("、", unlabeled));
        }

        if (round != null) {
            List<Map<String, Object>> unresolved = relationTargets(taskId, roundMembers, m).stream()
                    .filter(target -> !Set.of("ADOPTED", "EXCLUDED", "KEPT").contains(target.status()))
                    .map(target -> Map.<String, Object>of("targetKey", target.targetKey(), "status", target.status()))
                    .toList();
            if (!unresolved.isEmpty()) {
                throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "UNRESOLVED_RELATION_DISPUTES",
                        "请逐项处理比较轮的全部关系根结构后再最终确认", unresolved, null);
            }
        }

        UUID finalId = UUID.randomUUID();
        String contentHash = Hashes.sha256(m.payloadJson());
        boolean demo = "DEMO".equals(ctx.kind());
        List<SnapshotReadPort.ElementItem> elements = new ArrayList<>();
        for (var e : m.payload().elements()) {
            elements.add(new SnapshotReadPort.ElementItem(e.segmentId(), e.labelCode(), e.propositionText()));
        }
        annotations.persistAdjudicatedSnapshot(finalId, ctx, contentHash, elements, validation.normalized());
        if (round != null) {
            rounds.bindFinal(ctx, finalId, round.id());
        }
        for (UUID decisionId : m.decisionIds()) {
            repository.insertFinalMapping(finalId, decisionId);
        }
        UUID previous = currentPreparedResult(ctx);
        repository.recordFinalization(taskId, finalId, actor.userId(), ctx.activeSegId(), previous, roundId(round));
        if (previous != null) {
            annotations.recordValidity("ANNOTATION_SNAPSHOT", previous, "SUPERSEDED",
                    demo ? "DEMO_REPLACED" : "FINAL_REPLACED", finalId, actor.userId());
        }
        annotations.recordValidity("ANNOTATION_SNAPSHOT", finalId, "VALID", null, null, actor.userId());
        auditLog.record(actor.userId(), demo ? "DEMO_PREPARED" : "FINAL_SNAPSHOT_CREATED", "ANNOTATION_SNAPSHOT", finalId,
                operationId, java.util.Map.of("decisions", m.decisionIds().size()));
        if (demo) {
            taskPointers.setDemoPreparation(taskId, finalId, draftRevision);
        } else {
            taskPointers.setFinalSnapshot(taskId, finalId);
        }
        var result = new FinalizeResult(finalId.toString(), contentHash, m.decisionIds().size());
        if (operationId != null) {
            receipts.insert(actor.userId(), "TASK", taskId, operationId, requestHash, finalId,
                    "ANNOTATION_SNAPSHOT", Json.write(result));
        }
        return result;
    }

    // ------------------------------------------------------------ 端口

    private static UUID currentPreparedResult(TaskContext context) {
        if (!"DEMO".equals(context.kind())) return context.currentFinalId();
        return context.demoPreparedId() != null ? context.demoPreparedId() : context.publishedDemoId();
    }

    private static boolean isDemoPreparation(TaskContext context, SnapshotReadPort.SnapshotView snapshot) {
        return "DEMO".equals(context.kind()) && "DEMO".equals(snapshot.sourceKind()) && snapshot.ownerId() != null;
    }

    private FinalizeResult replayLegacyFinal(UUID taskId, long revision, boolean graphConfirmed,
                                              OperationReceipts.Receipt receipt) {
        var source = annotations.snapshotHeader(taskId, receipt.resultId()).orElse(null);
        var draft = repository.draft(taskId).orElse(null);
        var context = taskContext.context(taskId);
        if (graphConfirmed && source != null && "FINAL".equals(source.sourceKind())
                && Objects.equals(source.segVersionId(), context.activeSegId()) && draft != null
                && draft.comparisonRoundId() == null && draft.revision() == revision) {
            var legacy = materializer.materializeLegacyReceipt(taskId, context);
            String legacyHash = Hashes.sha256("finalize:" + taskId + ":" + revision + ":"
                    + context.activeSegId() + ":" + legacy.payloadJson());
            if (receipt.requestHash().equals(legacyHash)) {
                return new FinalizeResult(source.id().toString(), source.contentHash(), legacy.decisionIds().size());
            }
        }
        throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "同一操作键用于了不同载荷");
    }

    @Override
    public int pendingReviewCount(UUID taskId) {
        return repository.pendingReviews(taskId);
    }

    @Override
    public String comparisonRoundState(UUID taskId) {
        Round round = rounds.current(taskId);
        if (round == null) return "NONE";
        if (rounds.members(round.id()).stream().anyMatch(member -> !member.valid())) return "BLOCKED";
        // 仅在基准版来源失效时重放，以区分当前生效的 KEEP_CURRENT 与已撤销的历史决定。
        if (round.baseFinalSnapshotId() != null && rounds.hasInvalidFinalDependencies(round.baseFinalSnapshotId())) {
            try {
                materializer.materialize(taskId, taskContext.context(taskId), round.id());
            } catch (ApiException ex) {
                if ("COMPARISON_BASE_SOURCE_INVALID".equals(ex.code())) return "BLOCKED";
                throw ex;
            }
        }
        return "FROZEN";
    }

    @Override
    public boolean finalExists(UUID taskId) {
        return annotations.hasFinalSnapshot(taskId);
    }

    // ------------------------------------------------------------ 视图

    private AdjudicationDraftView view(UUID taskId, TaskContext ctx, Round round, boolean blocked,
                                       AdjudicationMaterializer.Materialized m) {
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
        List<String> expressions = formatter.formatRoots(relations, labeler, ordinalBySegment::get);

        List<Member> members = round == null ? List.of() : rounds.members(round.id());
        var memberBySnapshot = members.stream().collect(java.util.stream.Collectors.toMap(Member::snapshotId, member -> member));
        var sourceViews = ComparisonRoundService.formal(ctx)
                ? members.stream().map(member -> annotations.load(taskId, member.snapshotId())).toList()
                : annotations.personalSnapshots(taskId, ctx.activeSegId());
        List<AdjudicationDraftView.SubmissionColumn> submissions = new ArrayList<>();
        for (var s : sourceViews) {
            Map<String, String> subLabels = new LinkedHashMap<>();
            if (s.valid()) {
                for (var e : s.elements()) {
                    subLabels.put(e.segmentId(), e.labelCode());
                }
            }
            String name = s.ownerId() == null ? "未知"
                    : users.find(s.ownerId()).map(UserDirectoryPort.UserSummary::displayName).orElse("未知");
            var member = memberBySnapshot.get(s.snapshotId());
            submissions.add(new AdjudicationDraftView.SubmissionColumn(s.snapshotId().toString(),
                    String.valueOf(s.ownerId()), name, s.submittedAt().toString(), s.contentHash(),
                    subLabels, s.valid() ? expressionsOf(s, labeler, ordinalBySegment::get, guide) : List.of(),
                    s.valid() ? s.roots() : List.of(), s.valid(), member == null ? null : member.authorState()));
        }

        List<AdjudicationDraftView.DecisionView> decisionViews = new ArrayList<>();
        List<AdjudicationDraftView.DecisionView> historyDecisions = new ArrayList<>();
        Set<UUID> effective = new HashSet<>(m.decisionIds());
        for (AdjudicationDecision d : repository.decisions(taskId)) {
            String decider = users.find(d.decidedBy()).map(UserDirectoryPort.UserSummary::displayName)
                    .orElse("未知");
            boolean current = d.segVersionId().equals(ctx.activeSegId())
                    && Objects.equals(d.comparisonRoundId(), roundId(round))
                    && (!ComparisonRoundService.formal(ctx) || round != null);
            boolean sourceInvalid = current && "KEEP_CURRENT".equals(d.action())
                    && rounds.hasInvalidFinalDependencies(d.sourceSnapshotId());
            var decision = new AdjudicationDraftView.DecisionView(d.id().toString(), d.targetKind(),
                    d.targetKey(), d.action(), d.sourceSnapshotId() == null ? null : d.sourceSnapshotId().toString(),
                    d.sourceItemId(), d.decidedValue(), d.reason(), decider, d.createdAt().toString(),
                    d.previousDecisionId() == null ? null : d.previousDecisionId().toString(),
                    d.comparisonRoundId() == null ? null : d.comparisonRoundId().toString(),
                    current && !blocked && effective.contains(d.id()), sourceInvalid);
            (current ? decisionViews : historyDecisions).add(decision);
        }

        var draft = repository.draft(taskId).orElse(null);
        String draftValidity = blocked ? "STALE" : draft == null ? "VALID" : annotations.validityState("ADJUDICATION_DRAFT", draft.id());
        List<BaseFinalRoot> baseFinalRoots = List.of();
        if (round != null && round.baseFinalSnapshotId() != null && !blocked
                && !rounds.hasInvalidFinalDependencies(round.baseFinalSnapshotId())) {
            var base = annotations.load(taskId, round.baseFinalSnapshotId());
            var keys = RelationKeys.of(base);
            var baseExpressions = expressionsOf(base, labeler, ordinalBySegment::get, guide);
            var roots = new ArrayList<BaseFinalRoot>();
            for (int i = 0; i < base.roots().size(); i++) {
                String id = base.roots().get(i);
                roots.add(new BaseFinalRoot(canonicalRoot(base, keys, id), id,
                        i < baseExpressions.size() ? baseExpressions.get(i) : ""));
            }
            baseFinalRoots = roots;
        }

        return new AdjudicationDraftView(ctx.activeSegId().toString(), ctx.guideVersionId().toString(),
                draft == null ? 0 : draft.revision(), !blocked && draft != null
                        && draft.segVersionId().equals(ctx.activeSegId()) && draft.graphConfirmed()
                        && (!ComparisonRoundService.formal(ctx) || round != null)
                        && Objects.equals(draft.comparisonRoundId(), roundId(round)),
                m.payload().elements(), m.payload().relationNodes(), m.payload().roots(),
                expressions, graph, result.warnings(), m.elementSources(), decisionViews,
                submissions, repository.pendingReviews(taskId), repository.currentReviewCount(taskId, "RESOLVED"),
                draftValidity, ctx.revision(),
                round == null ? null : round.id().toString(), round == null ? null : round.revision(),
                blocked, historyDecisions, relationTargets(taskId, members, m), baseFinalRoots);
    }

    private static UUID roundId(Round round) {
        return round == null ? null : round.id();
    }

    private List<Member> requireValidRound(TaskContext task, Round round) {
        if (!ComparisonRoundService.formal(task)) {
            return List.of();
        }
        if (round == null || !task.activeSegId().equals(round.segVersionId())
                || !task.guideVersionId().equals(round.guideVersionId())) {
            throw ApiException.conflict("NO_COMPARISON_ROUND", "正式裁定需要先冻结符合当前切割和指南的比较轮");
        }
        List<Member> members = rounds.members(round.id());
        if (members.size() < 2) {
            throw ApiException.conflict(ErrorCodes.INSUFFICIENT_INDEPENDENT_SUBMISSIONS,
                    "正式裁定需要同一比较轮内至少两名独立作者");
        }
        List<Map<String, Object>> invalid = members.stream().filter(member -> !member.valid())
                .map(member -> Map.<String, Object>of("snapshotId", member.snapshotId(), "ownerId", member.ownerId()))
                .toList();
        if (!invalid.isEmpty()) {
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "COMPARISON_SOURCE_INVALID",
                    "本轮已有冻结来源失效，请重新选择来源并冻结新轮", invalid, null);
        }
        return members;
    }

    private static String canonicalRoot(SnapshotReadPort.SnapshotView source, RelationKeys keys, String rootId) {
        if (!source.roots().contains(rootId)) {
            throw ApiException.unprocessable(ErrorCodes.SOURCE_ITEM_MISSING, "来源提交中没有该顶层关系");
        }
        String key = keys.comparison().get(rootId);
        if (key == null) {
            throw ApiException.unprocessable(ErrorCodes.SOURCE_ITEM_MISSING, "来源关系不存在");
        }
        return key;
    }

    private List<RelationTarget> relationTargets(UUID taskId, List<Member> members,
                                                 AdjudicationMaterializer.Materialized materialized) {
        Map<String, List<RelationSource>> targets = new LinkedHashMap<>();
        Set<String> invalid = new HashSet<>();
        for (Member member : members) {
            var snapshot = annotations.load(taskId, member.snapshotId());
            var keys = RelationKeys.of(snapshot);
            for (String root : snapshot.roots()) {
                String target = canonicalRoot(snapshot, keys, root);
                targets.computeIfAbsent(target, key -> new ArrayList<>()).add(new RelationSource(
                        member.snapshotId().toString(), root, keys.original().get(root)));
                if (!member.valid()) {
                    invalid.add(target);
                }
            }
        }
        Set<String> pendingReviews = new HashSet<>();
        for (var issue : repository.reviews(taskId)) {
            if (!issue.historical() && issue.pending()) {
                String target = Json.readTree(issue.objectRef()).path("relationTargetKey").asText(null);
                if (target != null) {
                    pendingReviews.add(target);
                }
            }
        }
        return targets.entrySet().stream().map(entry -> {
            String target = entry.getKey();
            var decision = materialized.relationDecisions().get(target);
            String status;
            if (invalid.contains(target)) {
                status = "SOURCE_INVALID";
            } else if (pendingReviews.contains(target)
                    || entry.getValue().stream().anyMatch(source -> pendingReviews.contains(source.originalTargetKey()))) {
                status = "PENDING_REVIEW";
            } else if (decision == null) {
                status = materialized.revokedTargets().contains(target) ? "REVOKED" : "UNRESOLVED";
            } else {
                status = switch (decision.action()) {
                    case "ADOPT" -> "ADOPTED";
                    case "EXCLUDE" -> "EXCLUDED";
                    case "KEEP_CURRENT" -> "KEPT";
                    default -> "UNRESOLVED";
                };
            }
            return new RelationTarget(target, status, entry.getValue(), decision == null ? null : decision.id().toString());
        }).toList();
    }

    private List<String> expressionsOf(SnapshotReadPort.SnapshotView snapshot,
                                       java.util.function.Function<String, String> labeler,
                                       java.util.function.Function<String, Integer> ordinalOf,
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
        return formatter.formatRoots(result.normalized(), labeler, ordinalOf);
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
