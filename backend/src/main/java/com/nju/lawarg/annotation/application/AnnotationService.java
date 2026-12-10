package com.nju.lawarg.annotation.application;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.annotation.domain.AnnotationDraft;
import com.nju.lawarg.annotation.infrastructure.DraftRepository;
import com.nju.lawarg.annotation.infrastructure.ReceiptRepository;
import com.nju.lawarg.annotation.infrastructure.SegmentationRepository;
import com.nju.lawarg.annotation.infrastructure.SnapshotRepository;
import com.nju.lawarg.annotation.infrastructure.ValidityRepository;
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
import com.nju.lawarg.common.port.AnnotationProgressPort;
import com.nju.lawarg.common.port.SnapshotReadPort;
import com.nju.lawarg.common.port.TaskContext;
import com.nju.lawarg.common.port.TaskContextPort;
import com.nju.lawarg.common.port.TaskMemberPort;
import com.nju.lawarg.guide.application.GuideService;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.application.CurrentUserHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class AnnotationService implements SnapshotReadPort, AnnotationProgressPort {

    public record SegmentRef(String segmentId, int ordinal, int startCp, int endCp, String quote) {
    }

    public record DraftSegment(String segmentId, int ordinal, int startCp, int endCp, String quote,
                               String labelCode, String propositionText) {
    }

    public record DraftView(String segVersionId, String guideVersionId, long revision,
                            List<DraftSegment> segments,
                            List<ArgumentPayload.ElementInput> elements,
                            List<ArgumentPayload.RelationNodeInput> relationNodes,
                            List<String> roots, List<String> expressions,
                            GraphView graph, String graphStatus,
                            List<ValidationResult.Issue> warnings, boolean submitted,
                            String validity, long taskRevision,
                            String activeSegVersionId, boolean staleSegmentation) {
    }

    public record SaveDraftRequest(String segVersionId, String guideVersionId,
                                   List<ArgumentPayload.ElementInput> elements,
                                   List<ArgumentPayload.RelationNodeInput> relationNodes,
                                   List<String> roots) {
    }

    private final AuthorizationPolicy auth;
    private final TaskContextPort taskContext;
    private final TaskMemberPort taskMembers;
    private final GuideService guides;
    private final SegmentationRepository segmentation;
    private final DraftRepository drafts;
    private final SnapshotRepository snapshots;
    private final ReceiptRepository receipts;
    private final ValidityRepository validity;
    private final RelationValidator validator;
    private final ExpressionFormatter formatter;
    private final GraphProjector projector;
    private final com.nju.lawarg.common.port.TaskLockPort taskLocks;
    private final com.nju.lawarg.common.port.UserDirectoryPort users;
    private final com.nju.lawarg.common.AuditLog auditLog;

    public AnnotationService(AuthorizationPolicy auth, TaskContextPort taskContext, TaskMemberPort taskMembers,
                             GuideService guides, SegmentationRepository segmentation, DraftRepository drafts,
                             SnapshotRepository snapshots, ReceiptRepository receipts,
                             ValidityRepository validity, RelationValidator validator,
                             ExpressionFormatter formatter, GraphProjector projector,
                             com.nju.lawarg.common.port.TaskLockPort taskLocks,
                             com.nju.lawarg.common.port.UserDirectoryPort users,
                               com.nju.lawarg.common.AuditLog auditLog) {
        this.auth = auth;
        this.taskContext = taskContext;
        this.taskMembers = taskMembers;
        this.guides = guides;
        this.segmentation = segmentation;
        this.drafts = drafts;
        this.snapshots = snapshots;
        this.receipts = receipts;
        this.validity = validity;
        this.validator = validator;
        this.formatter = formatter;
        this.projector = projector;
        this.taskLocks = taskLocks;
        this.users = users;
        this.auditLog = auditLog;
    }

    // ------------------------------------------------------------ 草稿

    public DraftView getOwnDraft(UUID taskId) {
        auth.requireTaskAnnotator(taskId);
        CurrentUser user = CurrentUserHolder.require();
        TaskContext ctx = taskContext.context(taskId);
        if (ctx.activeSegId() == null) {
            throw ApiException.conflict(ErrorCodes.NO_UNIFIED_SEGMENTATION,
                    "任务尚未确认统一切割，不能进入要素与关系标注");
        }
        GuideRuleSet guide = guides.ruleSet(ctx.guideVersionId());
        AnnotationDraft draft = drafts.find(taskId, user.userId()).orElse(null);
        boolean stale = draft != null && !draft.segVersionId().equals(ctx.activeSegId());
        List<com.nju.lawarg.annotation.domain.Segment> segments =
                segmentation.segments(stale ? draft.segVersionId() : ctx.activeSegId());

        ArgumentPayload payload = draft == null
                ? new ArgumentPayload(ArgumentPayload.currentSchemaVersion(), List.of(), List.of(), List.of())
                : Json.read(draft.payload(), ArgumentPayload.class);
        Map<String, String> labels = new HashMap<>();
        Map<String, String> propositionTexts = new HashMap<>();
        for (ArgumentPayload.ElementInput e : safe(payload.elements())) {
            labels.put(e.segmentId(), e.labelCode());
            propositionTexts.put(e.segmentId(), e.propositionText());
        }
        List<DraftSegment> segmentViews = new ArrayList<>();
        for (var s : segments) {
            segmentViews.add(new DraftSegment(s.id().toString(), s.ordinal(), s.startCp(), s.endCp(),
                    s.quoteText(), labels.get(s.id().toString()), propositionTexts.get(s.id().toString())));
        }
        ValidationResult result = validator.validate(payload, guide, labels, !stale, false);
        boolean submitted = snapshots.existsPersonal(taskId, user.userId(), ctx.activeSegId());
        String validityState = draft == null ? "VALID" : validity.current("ANNOTATION_DRAFT", draft.id());
        return new DraftView(draft == null ? ctx.activeSegId().toString() : draft.segVersionId().toString(),
                ctx.guideVersionId().toString(),
                draft == null ? 0 : draft.revision(), segmentViews,
                safe(payload.elements()), safe(payload.relationNodes()), safe(payload.roots()),
                formatter.formatRoots(result.normalized(), labeler(segments)),
                project(result.normalized(), segments), "OK", result.warnings(), submitted,
                validityState, ctx.revision(), ctx.activeSegId().toString(), stale);
    }

    @Transactional
    public DraftView saveDraft(UUID taskId, SaveDraftRequest request, long expectedRevision) {
        auth.requireTaskAnnotator(taskId);
        CurrentUser user = CurrentUserHolder.require();
        taskLocks.lockTask(taskId);
        TaskContext ctx = taskContext.context(taskId);
        if (ctx.activeSegId() == null) {
            throw ApiException.conflict(ErrorCodes.NO_UNIFIED_SEGMENTATION, "任务尚未确认统一切割");
        }
        if (request.segVersionId() != null && !ctx.activeSegId().toString().equals(request.segVersionId())) {
            throw ApiException.stale(ErrorCodes.STALE_SEGMENTATION, "统一切割已更新，请核对依据后重新保存", ctx.revision());
        }
        if (request.guideVersionId() != null && !ctx.guideVersionId().toString().equals(request.guideVersionId())) {
            throw ApiException.stale(ErrorCodes.STALE_GUIDE, "草稿指南版本与任务不一致", ctx.revision());
        }
        GuideRuleSet guide = guides.ruleSet(ctx.guideVersionId());
        List<com.nju.lawarg.annotation.domain.Segment> segments = segmentation.segments(ctx.activeSegId());

        Map<String, String> labels = new LinkedHashMap<>();
        Set<String> known = new LinkedHashSet<>();
        for (var s : segments) {
            known.add(s.id().toString());
        }
        List<ArgumentPayload.ElementInput> elements = new ArrayList<>();
        if (request.elements() != null) {
            for (ArgumentPayload.ElementInput e : request.elements()) {
                if (e == null || e.segmentId() == null) {
                    continue;
                }
                if (!known.contains(e.segmentId())) {
                    throw ApiException.unprocessable(ErrorCodes.UNKNOWN_SEGMENT, "要素引用了不属于当前统一切割的片段");
                }
                if (e.labelCode() != null && !e.labelCode().isBlank()) {
                    if (!guide.hasLabel(e.labelCode())) {
                        throw ApiException.unprocessable(ErrorCodes.UNKNOWN_LABEL, "未知标签: " + e.labelCode());
                    }
                    labels.put(e.segmentId(), e.labelCode());
                } else {
                    labels.put(e.segmentId(), "");
                }
                elements.add(new ArgumentPayload.ElementInput(e.segmentId(), e.labelCode(), e.propositionText()));
            }
        }
        if (elements.size() != new LinkedHashSet<>(elements.stream()
                .map(ArgumentPayload.ElementInput::segmentId).toList()).size()) {
            throw ApiException.unprocessable(ErrorCodes.DUPLICATE_ELEMENT, "同一片段只能有一个要素标注");
        }

        ArgumentPayload payload = new ArgumentPayload(ArgumentPayload.currentSchemaVersion(), elements,
                request.relationNodes() == null ? List.of() : request.relationNodes(),
                request.roots() == null ? List.of() : request.roots());
        ValidationResult result = validator.validate(payload, guide, labels, true, false);
        if (!result.ok()) {
            throw ApiException.unprocessable(ErrorCodes.RELATION_INVALID, "关系结构校验未通过",
                    result.errors().stream().map(ValidationResult.Issue::toDetails).toList());
        }

        String json = Json.write(payload);
        String hash = Hashes.sha256(json);
        AnnotationDraft existing = drafts.find(taskId, user.userId()).orElse(null);
        if (existing != null && existing.revision() != expectedRevision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "草稿已在其他终端更新，请重新加载", existing.revision());
        }
        if (existing == null) {
            if (expectedRevision != 0) {
                throw ApiException.stale(ErrorCodes.STALE_REVISION, "尚无草稿，首次保存必须使用修订号 0", 0);
            }
            drafts.insert(UUID.randomUUID(), taskId, user.userId(), ctx.activeSegId(),
                    ctx.guideVersionId(), json, hash);
        } else {
            drafts.update(existing.id(), ctx.activeSegId(), ctx.guideVersionId(), json, hash);
        }
        // 结构变更后图示确认失效由裁定模块处理；此处不越权修改
        return getOwnDraft(taskId);
    }

    // ------------------------------------------------------------ 提交

    @Transactional
    public Map<String, Object> submit(UUID taskId, long draftRevision, UUID segVersionId, UUID operationId) {
        auth.requireTaskAnnotator(taskId);
        CurrentUser user = CurrentUserHolder.require();
        taskLocks.lockTask(taskId);
        TaskContext ctx = taskContext.context(taskId);
        if (ctx.activeSegId() == null) {
            throw ApiException.conflict(ErrorCodes.NO_UNIFIED_SEGMENTATION, "任务尚未确认统一切割");
        }
        if (segVersionId != null && !segVersionId.equals(ctx.activeSegId())) {
            throw ApiException.stale(ErrorCodes.STALE_SEGMENTATION, "统一切割已更新，请核对引用后重新提交",
                    ctx.revision());
        }
        String requestHash = Hashes.sha256("submit:" + taskId + ":" + draftRevision + ":" + ctx.activeSegId());
        var receipt = receipts.find(user.userId(), "TASK", taskId, operationId);
        if (!receipt.isEmpty()) {
            if (!receipt.get(0).requestHash().equals(requestHash)) {
                throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "同一操作键用于了不同载荷");
            }
            return Map.of("snapshotId", receipt.get(0).resultId().toString(), "contentHash",
                    snapshots.find(taskId, receipt.get(0).resultId())
                            .map(SnapshotRepository.SnapshotRow::contentHash).orElse(""));
        }

        AnnotationDraft draft = drafts.find(taskId, user.userId())
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.NO_DRAFT, "尚未保存标注草稿"));
        if (draft.revision() != draftRevision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "草稿已更新，请重新加载", draft.revision());
        }
        if (!draft.segVersionId().equals(ctx.activeSegId())) {
            throw ApiException.stale(ErrorCodes.STALE_SEGMENTATION, "草稿基于旧切割版本，不能提交", ctx.revision());
        }
        GuideRuleSet guide = guides.ruleSet(ctx.guideVersionId());
        List<com.nju.lawarg.annotation.domain.Segment> segments = segmentation.segments(ctx.activeSegId());
        ArgumentPayload payload = Json.read(draft.payload(), ArgumentPayload.class);

        Map<String, String> labels = new LinkedHashMap<>();
        for (ArgumentPayload.ElementInput e : safe(payload.elements())) {
            if (e.labelCode() != null && !e.labelCode().isBlank()) {
                labels.put(e.segmentId(), e.labelCode());
            }
        }
        List<String> unlabeled = new ArrayList<>();
        for (var s : segments) {
            String label = labels.get(s.id().toString());
            if (label == null || label.isBlank()) {
                unlabeled.add("P" + s.ordinal());
            }
        }
        if (!unlabeled.isEmpty()) {
            throw ApiException.unprocessable(ErrorCodes.INCOMPLETE_ANNOTATION,
                    "提交前必须完成全部片段的要素标注，未标注: " + String.join("、", unlabeled));
        }
        ValidationResult result = validator.validate(payload, guide, labels, true, true);
        if (!result.ok()) {
            throw ApiException.unprocessable(ErrorCodes.RELATION_INVALID, "关系结构校验未通过",
                    result.errors().stream().map(ValidationResult.Issue::toDetails).toList());
        }

        UUID snapshotId = UUID.randomUUID();
        String contentHash = Hashes.sha256(Json.write(payload) + ":" + draft.contentHash());
        snapshots.insertSnapshot(snapshotId, taskId, user.userId(), "PERSONAL", ctx.activeSegId(),
                ctx.guideVersionId(), contentHash, draft.revision());
        List<SnapshotReadPort.ElementItem> snapshotElements = new ArrayList<>();
        for (ArgumentPayload.ElementInput e : safe(payload.elements())) {
            snapshotElements.add(new SnapshotReadPort.ElementItem(e.segmentId(), e.labelCode(),
                    e.propositionText()));
        }
        snapshots.insertNormalized(snapshotId, ctx.activeSegId(), ctx.guideVersionId(),
                snapshotElements, result.normalized());
        receipts.insert(user.userId(), "TASK", taskId, operationId, requestHash, snapshotId, "ANNOTATION_SNAPSHOT");
        auditLog.record(user.userId(), "ANNOTATION_SUBMITTED", "ANNOTATION_SNAPSHOT", snapshotId,
                operationId, java.util.Map.of("taskId", taskId.toString()));
        return Map.of("snapshotId", snapshotId.toString(), "contentHash", contentHash,
                "segVersionId", ctx.activeSegId().toString());
    }

    // ------------------------------------------------------------ 快照读取

    @Override
    public SnapshotView load(UUID taskId, UUID snapshotId) {
        return snapshots.load(taskId, snapshotId);
    }

    @Override
    public List<SnapshotView> personalSnapshots(UUID taskId, UUID segVersionId) {
        return snapshots.personal(taskId, segVersionId).stream()
                .map(r -> snapshots.load(taskId, r.id())).toList();
    }

    public record SnapshotSummary(String snapshotId, String ownerId, String ownerName, String sourceKind,
                                  String submittedAt, String contentHash, boolean valid) {
    }

    /** 成果页可选的快照：本人个人提交 + 有效最终版；裁定者可见全部真实提交。 */
    public java.util.List<SnapshotSummary> listSnapshots(UUID taskId) {
        CurrentUser user = CurrentUserHolder.require();
        var access = auth.requireTaskRead(taskId);
        TaskContext ctx = taskContext.context(taskId);
        java.util.List<SnapshotSummary> out = new java.util.ArrayList<>();
        if (ctx.activeSegId() != null) {
            for (SnapshotReadPort.SnapshotView view : snapshots.personal(taskId, ctx.activeSegId()).stream()
                    .map(row -> snapshots.load(taskId, row.id())).toList()) {
                boolean mine = view.ownerId() != null && view.ownerId().equals(user.userId());
                if (!mine && !access.canAdjudicate()) {
                    continue;
                }
                String name = view.ownerId() == null ? "未知"
                        : users.find(view.ownerId()).map(com.nju.lawarg.common.port.UserDirectoryPort
                        .UserSummary::displayName).orElse("未知");
                out.add(new SnapshotSummary(view.snapshotId().toString(), String.valueOf(view.ownerId()),
                        name, view.sourceKind(), view.submittedAt().toString(), view.contentHash(), view.valid()));
            }
        }
        snapshots.currentFinal(taskId).ifPresent(id -> {
            var view = snapshots.load(taskId, id);
            out.add(new SnapshotSummary(view.snapshotId().toString(), null, "最终裁定版",
                    view.sourceKind(), view.submittedAt().toString(), view.contentHash(), view.valid()));
        });
        return out;
    }

    /** 标注员只看本人；裁定者可读真实提交与最终版；创建者只看有效最终版。 */
    public SnapshotView getAuthorized(UUID taskId, UUID snapshotId) {
        CurrentUser user = com.nju.lawarg.identity.application.CurrentUserHolder.require();
        var access = auth.requireTaskRead(taskId);
        SnapshotView view = snapshots.load(taskId, snapshotId);
        if ("PERSONAL".equals(view.sourceKind())) {
            if (view.ownerId() != null && view.ownerId().equals(user.userId())) {
                return view;
            }
            if (access.canAdjudicate()) {
                return view;
            }
            throw ApiException.notFound("提交不存在");
        }
        return view;
    }

    // ------------------------------------------------------------ 进度

    @Override
    public TaskProgress progress(UUID taskId) {
        var ctx = taskContext.context(taskId);
        List<UUID> annotators = taskMembers.activeAnnotatorIds(taskId);
        List<MemberSubmission> submissions = new ArrayList<>();
        int submitted = 0;
        if (ctx.activeSegId() != null) {
            for (UUID annotator : annotators) {
                boolean done = snapshots.existsPersonal(taskId, annotator, ctx.activeSegId());
                submissions.add(new MemberSubmission(annotator, done ? "SUBMITTED" : "NOT_SUBMITTED"));
                if (done) {
                    submitted++;
                }
            }
        } else {
            for (UUID annotator : annotators) {
                submissions.add(new MemberSubmission(annotator, "NOT_SUBMITTED"));
            }
        }
        return new TaskProgress(annotators.size(), submitted,
                !annotators.isEmpty() && submitted >= annotators.size(), submissions);
    }

    // ------------------------------------------------------------ 辅助

    private static <T> List<T> safe(List<T> list) {
        return list == null ? List.of() : list;
    }

    private GraphView project(NormalizedRelations relations,
                              List<com.nju.lawarg.annotation.domain.Segment> segments) {
        return projector.project(relations, labeler(segments), segment -> {
            for (var s : segments) {
                if (s.id().toString().equals(segment)) {
                    return s.ordinal();
                }
            }
            return 0;
        });
    }

    private static java.util.function.Function<String, String> labeler(
            List<com.nju.lawarg.annotation.domain.Segment> segments) {
        Map<String, Integer> ordinals = new HashMap<>();
        for (var s : segments) {
            ordinals.put(s.id().toString(), s.ordinal());
        }
        return segmentId -> {
            Integer o = ordinals.get(segmentId);
            return o == null ? "?" : "P" + o;
        };
    }

}
