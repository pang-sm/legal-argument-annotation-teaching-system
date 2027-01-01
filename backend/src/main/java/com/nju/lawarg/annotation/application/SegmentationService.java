package com.nju.lawarg.annotation.application;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.annotation.domain.MetricDefinition;
import com.nju.lawarg.annotation.domain.MetricRecord;
import com.nju.lawarg.annotation.domain.Segment;
import com.nju.lawarg.annotation.domain.SegmentationVersion;
import com.nju.lawarg.annotation.infrastructure.MetricRepository;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.annotation.infrastructure.SegmentationRepository;
import com.nju.lawarg.annotation.infrastructure.ValidityRepository;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.CodePoints;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.common.Json;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.common.port.ScopeReadPort;
import com.nju.lawarg.common.port.TaskContext;
import com.nju.lawarg.common.port.TaskContextPort;
import com.nju.lawarg.common.port.TaskMemberPort;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.application.CurrentUserHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.UUID;

@Service
public class SegmentationService {

    public record SpanInput(int startCp, int endCp) {
    }

    public record SpanView(String segmentId, int ordinal, int startCp, int endCp, String quote) {
    }

    public record ProposalView(String segVersionId, String state, long revision, List<SpanView> spans,
                               int reasonLengthCp, String reasonText, List<String> warnings,
                               SegmentationRepository.ProposalFeedback feedback) {
    }

    public record ProposalSummary(String segVersionId, String ownerId, String ownerName, String state,
                                  long revision, int segmentCount, List<Integer> boundaryEnds) {
    }

    public record ConfirmedSegmentation(UUID segVersionId, List<Integer> boundaryEnds, List<UUID> proposalIds,
                                        UUID metricId) {}

    public record UnifiedVersion(UUID segVersionId, Instant confirmedAt) {}

    /** Scope bounds reference the document revision; proposal boundaries start at zero in reasonText. */
    public record SegmentationComparison(UUID taskId, UUID documentRevisionId, UUID scopeId, int scopeStartCp,
                                         int scopeEndCp, String scopeHash, UUID guideVersionId, String reasonText,
                                         List<ProposalSummary> proposals, ConfirmedSegmentation confirmed,
                                         List<UnifiedVersion> unifiedVersions) {
    }

    public record MetricView(String id, String definitionId, String definitionCode, String value,
                             String numerator, String denominator, String evidence, List<String> inputIds,
                             String minimumValue, Integer pairCount, List<MetricRecord.Pair> pairs,
                             String scopeHash, Instant createdAt, UUID basisSegVersionId,
                             boolean passesFormalGate, boolean currentContextValid) {
    }

    public record UnifiedResult(String unifiedId, int segmentCount, int staleObjects, String contentHash, Long revision) {
    }

    private final AuthorizationPolicy auth;
    private final TaskContextPort taskContext;
    private final ScopeReadPort scopes;
    private final TaskMemberPort taskMembers;
    private final SegmentationRepository segmentation;
    private final MetricRepository metrics;
    private final ValidityRepository validity;
    private final OperationReceipts receipts;
    private final com.nju.lawarg.common.port.UserDirectoryPort users;
    private final com.nju.lawarg.common.port.TaskPointerPort taskPointers;
    private final com.nju.lawarg.common.port.TaskLockPort taskLocks;
    private final com.nju.lawarg.common.AuditLog auditLog;

    public SegmentationService(AuthorizationPolicy auth, TaskContextPort taskContext, ScopeReadPort scopes,
                               TaskMemberPort taskMembers,
                               SegmentationRepository segmentation, MetricRepository metrics,
                               ValidityRepository validity, OperationReceipts receipts,
                               com.nju.lawarg.common.port.UserDirectoryPort users,
                               com.nju.lawarg.common.port.TaskPointerPort taskPointers,
                               com.nju.lawarg.common.port.TaskLockPort taskLocks,
                               com.nju.lawarg.common.AuditLog auditLog) {
        this.auth = auth;
        this.taskContext = taskContext;
        this.scopes = scopes;
        this.taskMembers = taskMembers;
        this.segmentation = segmentation;
        this.metrics = metrics;
        this.validity = validity;
        this.receipts = receipts;
        this.users = users;
        this.taskPointers = taskPointers;
        this.taskLocks = taskLocks;
        this.auditLog = auditLog;
    }

    // ------------------------------------------------------------ 个人提案

    public ProposalView getOwnProposal(UUID taskId) {
        auth.requireTaskAnnotator(taskId);
        CurrentUser user = CurrentUserHolder.require();
        TaskContext ctx = taskContext.context(taskId);
        SegmentationVersion proposal = segmentation.findProposal(taskId, user.userId()).orElse(null);
        if (proposal == null) {
            return new ProposalView(null, "NOT_STARTED", 0, List.of(),
                    CodePoints.length(ctx.reasonText()), ctx.reasonText(), List.of(), null);
        }
        List<Segment> segments = segmentation.segments(proposal.id());
        List<SpanView> spans = segments.stream()
                .map(s -> new SpanView(s.id().toString(), s.ordinal(), s.startCp(), s.endCp(), s.quoteText()))
                .toList();
        return new ProposalView(proposal.id().toString(), proposal.state(), proposal.revision(), spans,
                CodePoints.length(ctx.reasonText()), ctx.reasonText(), List.of(), segmentation.feedback(proposal.id()).orElse(null));
    }

    @Transactional
    public ProposalView saveProposal(UUID taskId, List<SpanInput> spans, long expectedRevision) {
        auth.requireTaskAnnotator(taskId);
        CurrentUser user = CurrentUserHolder.require();
        taskLocks.lockTask(taskId);
        auth.requireTaskAnnotator(taskId);
        TaskContext ctx = taskContext.context(taskId);
        String reason = ctx.reasonText();
        int length = CodePoints.length(reason);
        List<SpanInput> orderedSpans = validateCoverage(spans, length);

        SegmentationVersion proposal = segmentation.findProposal(taskId, user.userId()).orElse(null);
        long currentRevision = proposal == null ? 0 : proposal.revision();
        if (expectedRevision != currentRevision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "切割提案已在其他终端更新，请重新加载", currentRevision);
        }
        if (proposal != null && "SUBMITTED".equals(proposal.state())) {
            throw ApiException.conflict(ErrorCodes.PROPOSAL_SUBMITTED, "已提交的切割提案不可再修改");
        }
        String hash = hashSpans(reason, orderedSpans);
        UUID versionId = proposal == null
                ? segmentation.insertProposal(taskId, ctx.scopeId(), user.userId(), hash)
                : proposal.id();
        if (proposal != null) {
            segmentation.updateProposal(versionId, hash);
        }
        segmentation.deleteSegments(versionId);
        int ordinal = 1;
        List<SpanView> views = new ArrayList<>();
        for (SpanInput span : orderedSpans) {
            String quote = CodePoints.substring(reason, span.startCp(), span.endCp());
            segmentation.insertSegment(versionId, ordinal, span.startCp(), span.endCp(), quote);
            views.add(new SpanView(null, ordinal, span.startCp(), span.endCp(), quote));
            ordinal++;
        }
        // 重新读取以获得真实片段 ID
        views = segmentation.segments(versionId).stream()
                .map(s -> new SpanView(s.id().toString(), s.ordinal(), s.startCp(), s.endCp(), s.quoteText()))
                .toList();
        SegmentationVersion updated = segmentation.find(versionId)
                .orElseThrow(() -> ApiException.notFound("切割版本不存在"));
        return new ProposalView(versionId.toString(), updated.state(), updated.revision(), views,
                length, reason, List.of(), null);
    }

    public record ProposalSubmission(UUID proposalId, String state, long revision) {}

    @Transactional
    public ProposalSubmission submitProposal(UUID taskId, long revision, UUID operationId) {
        auth.requireTaskAnnotator(taskId);
        CurrentUser user = CurrentUserHolder.require();
        taskLocks.lockTask(taskId);
        auth.requireTaskAnnotator(taskId);
        var key = new OperationReceipts.Key(user.userId(), "PROPOSAL_SUBMIT", taskId, operationId);
        String requestHash = OperationReceipts.requestHash(revision);
        var replay = receipts.replay(key, requestHash, ProposalSubmission.class);
        if (replay.isPresent()) return replay.get();
        var previous = receipts.find(user.userId(), "TASK", taskId, operationId);
        if (!previous.isEmpty()) {
            var old = previous.getFirst();
            OperationReceipts.requireMatchingHash(old.requestHash(),
                    Hashes.sha256("submit-proposal:" + old.resultId() + ":" + revision));
            return new ProposalSubmission(old.resultId(), "SUBMITTED", revision + 1);
        }
        SegmentationVersion proposal = segmentation.findProposal(taskId, user.userId())
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.NO_PROPOSAL, "尚未保存切割提案"));
        if ("SUBMITTED".equals(proposal.state()) && proposal.revision() == revision) {
            throw ApiException.conflict(ErrorCodes.PROPOSAL_SUBMITTED, "切割提案已提交");
        }
        if (proposal.revision() != revision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "切割提案已更新，请重新加载", proposal.revision());
        }
        TaskContext ctx = taskContext.context(taskId);
        validateCoverage(segmentation.segments(proposal.id()).stream()
                .map(s -> new SpanInput(s.startCp(), s.endCp())).toList(),
                CodePoints.length(ctx.reasonText()));
        segmentation.markSubmitted(proposal.id());
        var result = new ProposalSubmission(proposal.id(), "SUBMITTED", revision + 1);
        receipts.save(key, requestHash, proposal.id(), "SEGMENTATION_PROPOSAL", result);
        return result;
    }

    @Transactional
    public SegmentationRepository.ProposalFeedback returnProposal(UUID taskId, UUID proposalId, String note,
                                                                   long expected, UUID operation) {
        auth.requireTaskAdjudicator(taskId);
        var actor = CurrentUserHolder.require();
        taskLocks.lockTask(taskId);
        auth.requireTaskAdjudicator(taskId);
        var ctx = taskContext.context(taskId);
        if (!"FORMAL".equals(ctx.kind())) {
            throw ApiException.conflict(ErrorCodes.INVALID_TASK_KIND, "正式提案退修仅适用于正式任务");
        }
        if (note == null || note.isBlank() || CodePoints.length(note.strip()) > 2000) {
            throw ApiException.unprocessable("INVALID_PROPOSAL_FEEDBACK", "请填写明确的切割错误或修改说明");
        }
        var source = segmentation.find(proposalId)
                .filter(item -> item.proposal() && taskId.equals(item.taskId()) && "SUBMITTED".equals(item.state()))
                .orElseThrow(() -> ApiException.notFound("已提交提案不存在"));
        var key = new OperationReceipts.Key(actor.userId(), "PROPOSAL_RETURN", proposalId, operation);
        var hash = OperationReceipts.requestHash(List.of(expected, note.strip()));
        var replay = receipts.replay(key, hash, SegmentationRepository.ProposalFeedback.class);
        if (replay.isPresent()) return replay.get();
        if (source.revision() != expected) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "提案修订号已变化", source.revision());
        }
        if (segmentation.feedback(proposalId).isPresent()) {
            throw ApiException.conflict("PROPOSAL_ALREADY_RETURNED", "该提案已有退修记录");
        }
        var feedback = segmentation.addFeedback(taskId, proposalId, actor.userId(), note.strip());
        receipts.save(key, hash, proposalId, "PROPOSAL_FEEDBACK", feedback);
        return feedback;
    }

    @Transactional
    public ProposalView reviseOwnProposal(UUID taskId, long expected, UUID operation) {
        auth.requireTaskAnnotator(taskId);
        var actor = CurrentUserHolder.require();
        taskLocks.lockTask(taskId);
        auth.requireTaskAnnotator(taskId);
        var key = new OperationReceipts.Key(actor.userId(), "PROPOSAL_REVISE", taskId, operation);
        var hash = OperationReceipts.requestHash(expected);
        var replay = receipts.replay(key, hash, ProposalView.class);
        if (replay.isPresent()) return replay.get();
        var source = segmentation.findProposal(taskId, actor.userId())
                .orElseThrow(() -> ApiException.notFound("已提交提案不存在"));
        if (source.revision() != expected) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "提案修订号已变化", source.revision());
        }
        if (!"SUBMITTED".equals(source.state()) || segmentation.feedback(source.id()).isEmpty()) {
            throw ApiException.conflict("PROPOSAL_NOT_RETURNED", "当前提案没有待处理退修");
        }
        UUID draftId = segmentation.reviseProposal(source);
        var view = getOwnProposal(taskId);
        receipts.save(key, hash, draftId, "SEGMENTATION_PROPOSAL", view);
        return view;
    }

    /** 统一切割的只读片段列表；已发布的 DEMO 示范对所有登录用户开放，用于学习与教学建课。 */
    public List<SpanView> unifiedSegments(UUID taskId) {
        TaskContext ctx = taskContext.context(taskId);
        boolean publishedDemo = ctx.publishedDemoId() != null;
        if (!publishedDemo) {
            auth.requireTaskRead(taskId);
        } else {
            auth.requireAuthenticated();
        }
        if (ctx.activeSegId() == null) {
            return List.of();
        }
        return segmentation.segments(ctx.activeSegId()).stream()
                .map(s -> new SpanView(s.id().toString(), s.ordinal(), s.startCp(), s.endCp(), s.quoteText()))
                .toList();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<ProposalSummary> listProposals(UUID taskId, UUID ownerId, String state, PageRequest page) {
        var rights = auth.requireTaskRead(taskId);
        UUID actor = CurrentUserHolder.require().userId();
        if (state != null && !Set.of("DRAFT", "SUBMITTED").contains(state)) {
            throw ApiException.unprocessable("INVALID_PROPOSAL_STATE", "未知提案状态");
        }
        boolean canReview = rights.canAdjudicate();
        boolean canManage = rights.creator() || rights.manager();
        var visible = segmentation.proposalHistory(taskId).stream()
                .filter(p -> (canReview || canManage) ? "SUBMITTED".equals(p.state()) : actor.equals(p.ownerId()))
                .filter(p -> ownerId == null || ownerId.equals(p.ownerId()))
                .filter(p -> state == null || state.equals(p.state())).toList();
        var items = visible.stream().skip(page.offset()).limit(page.pageSize()).map(p -> {
            String name = users.find(p.ownerId()).map(value -> value.displayName()).orElse("未知账号");
            List<Integer> full = segmentation.boundaryEnds(p.id());
            return new ProposalSummary(p.id().toString(), p.ownerId().toString(), name, p.state(),
                    p.revision(), full.size(), canReview || actor.equals(p.ownerId()) ? full : List.of());
        }).toList();
        return PageView.of(page, items, visible.size());
    }

    public record UnifiedHistory(UUID id, UUID previousId, Instant confirmedAt, UUID confirmedBy,
                                 boolean current, List<SpanView> segments) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<UnifiedHistory> unifiedHistory(UUID taskId, UUID versionId, PageRequest page) {
        auth.requireTaskRead(taskId);
        var active = taskContext.context(taskId).activeSegId();
        var matching = segmentation.confirmedVersions(taskId).stream()
                .filter(v -> versionId == null || versionId.equals(v.id())).toList();
        if (versionId != null && matching.isEmpty()) throw ApiException.notFound("统一切割版本不存在");
        var items = matching.stream().skip(page.offset()).limit(page.pageSize())
                .map(v -> new UnifiedHistory(v.id(), v.parentId(), v.createdAt(), v.confirmedBy(),
                        v.id().equals(active), segmentation.segments(v.id()).stream()
                        .map(seg -> new SpanView(seg.id().toString(), seg.ordinal(), seg.startCp(), seg.endCp(), seg.quoteText()))
                        .toList())).toList();
        return PageView.of(page, items, matching.size());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SegmentationComparison segmentationComparison(UUID taskId) {
        auth.requireTaskAdjudicator(taskId);
        TaskContext ctx = taskContext.context(taskId);
        UUID active = ctx.activeSegId();
        ConfirmedSegmentation confirmed = active == null ? null
                : new ConfirmedSegmentation(active, segmentation.boundaryEnds(active), segmentation.sources(active),
                        requireVersion(active).confirmationMetricId());
        return new SegmentationComparison(taskId, ctx.documentRevisionId(), ctx.scopeId(), ctx.scopeStartCp(),
                ctx.scopeEndCp(), ctx.scopeHash(), ctx.guideVersionId(), ctx.reasonText(),
                submittedProposalSummaries(taskId), confirmed, segmentation.confirmedVersions(taskId).stream()
                        .map(version -> new UnifiedVersion(version.id(), version.createdAt())).toList());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SegmentationMigrationAdvisor.Advice migrationAdvice(UUID taskId, UUID oldId, UUID newId) {
        auth.requireTaskRead(taskId);
        if (oldId.equals(newId)) {
            throw ApiException.unprocessable("SAME_SEGMENTATION_VERSION", "请选择两个不同的统一切割版本");
        }
        SegmentationVersion oldVersion = migrationVersion(taskId, oldId);
        SegmentationVersion newVersion = migrationVersion(taskId, newId);
        ScopeReadPort.ScopeEvidence oldBasis = scopes.evidence(oldVersion.scopeId());
        ScopeReadPort.ScopeEvidence newBasis = scopes.evidence(newVersion.scopeId());
        boolean aligned = SegmentationMigrationAdvisor.sameCoordinates(oldBasis, newBasis);
        return SegmentationMigrationAdvisor.compare(oldId, newId, oldBasis, newBasis,
                aligned ? segmentation.segments(oldId) : List.of(),
                aligned ? segmentation.segments(newId) : List.of());
    }

    private SegmentationVersion migrationVersion(UUID taskId, UUID id) {
        return segmentation.find(id).filter(version -> version.taskId().equals(taskId) && version.unified()
                        && "CONFIRMED".equals(version.state()))
                .orElseThrow(() -> ApiException.notFound("统一切割版本不存在或不属于当前任务"));
    }

    private List<ProposalSummary> submittedProposalSummaries(UUID taskId) {
        List<ProposalSummary> out = new ArrayList<>();
        for (SegmentationVersion p : segmentation.submittedProposals(taskId)) {
            List<Integer> ends = segmentation.boundaryEnds(p.id());
            String name = users.find(p.ownerId()).map(u -> u.displayName()).orElse("未知账号");
            out.add(new ProposalSummary(p.id().toString(), p.ownerId().toString(), name, p.state(),
                    p.revision(), ends.size(), ends));
        }
        return out;
    }

    // ------------------------------------------------------------ 一致性指标

    public List<MetricDefinition> definitions(UUID taskId) {
        auth.requireTaskRead(taskId);
        return metrics.listDefinitions();
    }

    @Transactional
    public MetricView recordMetric(UUID taskId, UUID definitionId, List<UUID> proposalIds,
                                   BigDecimal claimedValue, String evidence) {
        auth.requireTaskAdjudicator(taskId);
        taskLocks.lockTask(taskId);
        auth.requireTaskAdjudicator(taskId);
        CurrentUser actor = CurrentUserHolder.require();
        TaskContext ctx = taskContext.context(taskId);
        if (!"FORMAL".equals(ctx.kind())) {
            throw ApiException.unprocessable("METRIC_NOT_APPLICABLE", "DEMO 示范不登记正式切割一致率");
        }
        MetricDefinition definition = requireApprovedDefinition(definitionId);
        if (proposalIds == null || proposalIds.size() < 2) {
            throw ApiException.unprocessable(ErrorCodes.INSUFFICIENT_INPUT, "一致性指标至少需要两份独立提案");
        }
        List<SegmentationVersion> versions = submittedProposals(ctx, proposalIds);
        requireActiveFormalAuthors(taskId, versions);
        List<List<Integer>> boundaries = new ArrayList<>();
        for (SegmentationVersion version : versions) {
            List<Integer> ends = new ArrayList<>(segmentation.boundaryEnds(version.id()));
            if (ends.isEmpty() || ends.getLast() != CodePoints.length(ctx.reasonText())) {
                throw ApiException.conflict(ErrorCodes.STALE_INPUT, "提案无法对应当前理由原文的完整区间");
            }
            ends.addFirst(0);
            boundaries.add(ends);
        }

        List<MetricRecord.Pair> pairs = new ArrayList<>();
        List<Overlap> overlaps = pairOverlaps(boundaries);
        int index = 0;
        for (int i = 0; i < versions.size(); i++) {
            SegmentationVersion left = versions.get(i);
            for (int j = i + 1; j < versions.size(); j++) {
                SegmentationVersion right = versions.get(j);
                Overlap overlap = overlaps.get(index++);
                pairs.add(new MetricRecord.Pair(left.ownerId(), right.ownerId(), left.id(), right.id(),
                        overlap.intersection(), overlap.union(), overlap.ratio().setScale(12, RoundingMode.HALF_UP)));
            }
        }
        BigDecimal computed = average(overlaps);
        if (claimedValue != null && claimedValue.setScale(6, RoundingMode.HALF_UP).compareTo(computed) != 0) {
            throw ApiException.unprocessable(ErrorCodes.METRIC_MISMATCH,
                    "登记值与服务端按已批准口径重算的结果不一致");
        }
        BigDecimal minimum = overlaps.stream().map(Overlap::ratio).min(BigDecimal::compareTo).orElseThrow()
                .setScale(6, RoundingMode.HALF_UP);
        Overlap onlyPair = overlaps.size() == 1 ? overlaps.getFirst() : null;
        var record = new MetricRecord(UUID.randomUUID(), taskId, definitionId,
                proposalIds.stream().map(UUID::toString).toList(), ctx.scopeHash(),
                onlyPair == null ? null : BigDecimal.valueOf(onlyPair.intersection()),
                onlyPair == null ? null : BigDecimal.valueOf(onlyPair.union()),
                computed, evidence == null ? "" : evidence, actor.userId(), true, null,
                ctx.activeSegId(), pairs, minimum, pairs.size());
        metrics.insertRecord(record);
        return metricView(metrics.findRecord(record.id()).orElseThrow(), definition, ctx);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<MetricView> listMetrics(UUID taskId) {
        auth.requireTaskAdjudicator(taskId);
        TaskContext ctx = taskContext.context(taskId);
        return metrics.records(taskId).stream()
                .map(r -> metricView(r, metrics.findDefinition(r.definitionId()).orElseThrow(), ctx)).toList();
    }

    private MetricView metricView(MetricRecord r, MetricDefinition definition, TaskContext ctx) {
        boolean validContext = "FORMAL".equals(ctx.kind()) && r.confirmed() && definition.confirmed()
                && definition.supportsBoundaryAgreement() && metricBasisMatches(r, ctx)
                && hasCurrentValidMetricInputs(ctx, r.inputIds());
        boolean eligible = validContext && r.exceedsThreshold();
        return new MetricView(r.id().toString(), r.definitionId().toString(), definition.versionCode(),
                decimal(r.value()), decimal(r.numerator()), decimal(r.denominator()), r.evidence(), r.inputIds(),
                decimal(r.minimumValue()), r.pairCount(), r.pairs(), r.scopeHash(), r.createdAt(),
                r.basisSegVersionId(), eligible, validContext);
    }

    private boolean hasCurrentValidMetricInputs(TaskContext ctx, List<String> inputIds) {
        if (inputIds == null || inputIds.size() < 2) {
            return false;
        }
        Set<UUID> seenIds = new HashSet<>();
        Set<UUID> seenOwners = new HashSet<>();
        Set<UUID> assigned = Set.copyOf(taskMembers.activeAnnotatorIds(ctx.taskId()));
        int reasonLength = CodePoints.length(ctx.reasonText());
        for (String rawId : inputIds) {
            if (rawId == null) {
                return false;
            }
            final UUID id;
            try {
                id = UUID.fromString(rawId);
            } catch (IllegalArgumentException invalid) {
                return false;
            }
            if (!seenIds.add(id)) {
                return false;
            }
            SegmentationVersion proposal = segmentation.find(id).orElse(null);
            if (proposal == null || !proposal.proposal() || !"SUBMITTED".equals(proposal.state())
                    || !proposal.taskId().equals(ctx.taskId()) || !proposal.scopeId().equals(ctx.scopeId())) {
                return false;
            }
            if (segmentation.feedback(id).isPresent()) {
                return false;
            }
            if (!seenOwners.add(proposal.ownerId())) {
                return false;
            }
            if (segmentation.findProposal(ctx.taskId(), proposal.ownerId())
                    .filter(latest -> latest.id().equals(id)).isEmpty()) {
                return false;
            }
            if (!assigned.contains(proposal.ownerId()) || users.find(proposal.ownerId())
                    .filter(user -> user.active() && user.roles().contains("ANNOTATOR")).isEmpty()) {
                return false;
            }
            List<Integer> ends = segmentation.boundaryEnds(id);
            if (ends.isEmpty() || ends.getLast() != reasonLength) {
                return false;
            }
        }
        return true;
    }

    private static String decimal(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }

    private MetricDefinition requireApprovedDefinition(UUID id) {
        MetricDefinition definition = metrics.findDefinition(id)
                .orElseThrow(() -> ApiException.conflict(ErrorCodes.METRIC_NOT_READY, "找不到一致性指标口径"));
        if (!definition.supportsBoundaryAgreement() || !definition.confirmed()) {
            throw ApiException.conflict(ErrorCodes.METRIC_NOT_READY, "当前一致性计算口径尚未确认，需要登记书面批准依据");
        }
        return definition;
    }

    private List<SegmentationVersion> submittedProposals(TaskContext ctx, List<UUID> ids) {
        Set<UUID> owners = new LinkedHashSet<>();
        List<SegmentationVersion> out = new ArrayList<>();
        for (UUID id : ids) {
            SegmentationVersion proposal = segmentation.find(id)
                    .orElseThrow(() -> ApiException.conflict(ErrorCodes.STALE_INPUT, "提案不存在"));
            if (!proposal.proposal() || !"SUBMITTED".equals(proposal.state())
                    || !proposal.taskId().equals(ctx.taskId()) || !proposal.scopeId().equals(ctx.scopeId())) {
                throw ApiException.conflict(ErrorCodes.STALE_INPUT, "提案未提交或与本任务的理由范围不匹配");
            }
            if (segmentation.feedback(id).isPresent()) {
                throw ApiException.conflict(ErrorCodes.STALE_INPUT, "退修提案不能用于重新计算或确认切割");
            }
            if (!owners.add(proposal.ownerId())) {
                throw ApiException.unprocessable("DUPLICATE_OWNER_PROPOSAL", "每位标注员只能纳入一份独立提案");
            }
            out.add(proposal);
        }
        return out;
    }

    private void requireActiveFormalAuthors(UUID taskId, List<SegmentationVersion> versions) {
        Set<UUID> assigned = Set.copyOf(taskMembers.activeAnnotatorIds(taskId));
        for (SegmentationVersion version : versions) {
            UUID owner = version.ownerId();
            if (!assigned.contains(owner) || users.find(owner)
                    .filter(user -> user.active() && user.roles().contains("ANNOTATOR")).isEmpty()) {
                throw ApiException.conflict(ErrorCodes.STALE_INPUT, "提案作者已失去本任务的标注资格");
            }
        }
    }

    private static boolean metricBasisMatches(MetricRecord metric, TaskContext ctx) {
        return metric.pairCount() != null && metric.taskId().equals(ctx.taskId())
                && metric.scopeHash().equals(ctx.scopeHash())
                && Objects.equals(metric.basisSegVersionId(), ctx.activeSegId());
    }

    private record Overlap(int intersection, int union) {
        BigDecimal ratio() {
            return union == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(intersection)
                    .divide(BigDecimal.valueOf(union), 24, RoundingMode.HALF_UP);
        }
    }

    private static List<Overlap> pairOverlaps(List<List<Integer>> boundaries) {
        List<Set<Integer>> distinct = boundaries.stream().map(Set::copyOf).toList();
        List<Overlap> overlaps = new ArrayList<>();
        for (int i = 0; i < distinct.size(); i++) {
            Set<Integer> left = distinct.get(i);
            for (int j = i + 1; j < distinct.size(); j++) {
                Set<Integer> right = distinct.get(j);
                Set<Integer> common = new HashSet<>(left);
                common.retainAll(right);
                overlaps.add(new Overlap(common.size(), left.size() + right.size() - common.size()));
            }
        }
        return overlaps;
    }

    private static BigDecimal average(List<Overlap> overlaps) {
        return overlaps.isEmpty() ? BigDecimal.ZERO : overlaps.stream().map(Overlap::ratio)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(overlaps.size()), 6, RoundingMode.HALF_UP);
    }

    public static BigDecimal boundaryAgreement(List<List<Integer>> boundaries) {
        return average(pairOverlaps(boundaries));
    }

    // ------------------------------------------------------------ 统一切割

    @Transactional
    public UnifiedResult confirmUnified(UUID taskId, List<UUID> proposalIds, List<SpanInput> spans,
                                        UUID metricId, String reason, UUID operationId, long expectedRevision) {
        auth.requireTaskAdjudicator(taskId);
        CurrentUser actor = CurrentUserHolder.require();
        taskLocks.lockTask(taskId);
        auth.requireTaskAdjudicator(taskId);
        if (operationId == null) {
            throw ApiException.invalid(ErrorCodes.MISSING_OPERATION_ID, "统一切割确认必须携带 operationId");
        }
        record UnifiedRequest(List<UUID> proposalIds, List<SpanInput> spans, UUID metricId, String reason,
                              long expectedRevision) { }
        String requestHash = Hashes.sha256(Json.write(new UnifiedRequest(proposalIds, spans, metricId,
                reason, expectedRevision)));
        var previous = receipts.find(actor.userId(), "UNIFIED", taskId, operationId);
        if (!previous.isEmpty()) {
            var receipt = previous.get(0);
            var result = Json.read(receipt.responseBody(), UnifiedResult.class);
            // Older receipts omitted If-Match. The recorded response identifies the version they accepted.
            if (!receipt.requestHash().equals(requestHash)) {
                record LegacyUnifiedRequest(List<UUID> proposalIds, List<SpanInput> spans, UUID metricId, String reason) { }
                String previousHash = Hashes.sha256(Json.write(new LegacyUnifiedRequest(proposalIds, spans, metricId, reason)));
                boolean changedRevision = result.revision() != null && result.revision() - 1 != expectedRevision;
                if (changedRevision || !receipt.requestHash().equals(previousHash)) {
                    throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "同一操作编号不能用于不同的统一切割请求");
                }
            }
            return result;
        }
        TaskContext ctx = taskContext.context(taskId);
        if (ctx.revision() != expectedRevision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "任务已更新，请按最新统一切割依据重新确认", ctx.revision());
        }
        String reasonText = ctx.reasonText();
        int length = CodePoints.length(reasonText);
        List<SpanInput> orderedSpans = validateCoverage(spans, length);

        boolean formal = "FORMAL".equals(ctx.kind());
        List<UUID> ids = proposalIds == null ? List.of() : proposalIds;
        List<SegmentationVersion> versions = submittedProposals(ctx, ids);
        if (formal) {
            if (versions.size() < 2) {
                throw ApiException.conflict(ErrorCodes.INSUFFICIENT_INDEPENDENT_PROPOSALS,
                        "统一切割必须基于两名不同账号的真实已提交提案");
            }
            requireActiveFormalAuthors(taskId, versions);
            if (versions.size() > 2) {
                throw ApiException.conflict("MULTI_PERSON_POLICY_PENDING",
                        "多人切割一致率的正式通过口径待领域批准");
            }
            if (metricId == null) {
                throw ApiException.conflict(ErrorCodes.METRIC_NOT_READY, "正式统一确认需要已批准的一致性指标记录");
            }
            MetricRecord record = metrics.findRecord(metricId)
                    .orElseThrow(() -> ApiException.conflict(ErrorCodes.METRIC_NOT_READY, "一致性指标记录不存在"));
            if (!record.taskId().equals(taskId)) {
                throw ApiException.conflict(ErrorCodes.STALE_INPUT, "指标记录不属于本任务");
            }
            requireApprovedDefinition(record.definitionId());
            if (!record.confirmed()) {
                throw ApiException.conflict(ErrorCodes.METRIC_NOT_READY, "指标记录未按已批准口径登记");
            }
            if (!metricBasisMatches(record, ctx)
                    || !Set.copyOf(record.inputIds()).equals(Set.copyOf(ids.stream().map(UUID::toString).toList()))) {
                throw ApiException.conflict(ErrorCodes.STALE_INPUT, "指标记录未绑定当前切割依据及本次实际提案，请重新登记");
            }
            if (!record.exceedsThreshold()) {
                throw ApiException.stale(ErrorCodes.BELOW_THRESHOLD,
                        "切割一致性必须严格大于 80% 才能确认统一切割", ctx.revision());
            }
        }

        String hash = hashSpans(reasonText, orderedSpans);
        UUID unifiedId = segmentation.insertUnified(taskId, ctx.scopeId(), actor.userId(), hash,
                formal ? metricId : null);
        int ordinal = 1;
        for (SpanInput span : orderedSpans) {
            segmentation.insertSegment(unifiedId, ordinal++, span.startCp(), span.endCp(),
                    CodePoints.substring(reasonText, span.startCp(), span.endCp()));
        }
        for (UUID id : ids) {
            segmentation.insertSource(unifiedId, id, reason == null ? "" : reason);
        }
        int stale = validity.invalidateDownstream(taskId, unifiedId, actor.userId(), unifiedId);
        // 任务指针在同一事务内切换，避免只切换一半
        taskPointers.setActiveSegmentation(taskId, unifiedId);
        auditLog.record(actor.userId(), "UNIFIED_SEGMENTATION_CONFIRMED", "SEGMENTATION_VERSION",
                unifiedId, operationId, java.util.Map.of("segments", spans.size(), "staleObjects", stale));
        var result = new UnifiedResult(unifiedId.toString(), spans.size(), stale, hash, ctx.revision() + 1);
        receipts.insert(actor.userId(), "UNIFIED", taskId, operationId, requestHash, unifiedId,
                "UNIFIED_SEGMENTATION", Json.write(result));
        return result;
    }

    // ------------------------------------------------------------ 校验

    public static List<SpanInput> validateCoverage(List<SpanInput> spans, int length) {
        if (spans == null || spans.isEmpty() || spans.stream().anyMatch(Objects::isNull)) {
            throw ApiException.unprocessable(ErrorCodes.SEGMENTATION_INCOMPLETE, "切割片段不能为空");
        }
        List<SpanInput> sorted = new ArrayList<>(spans);
        sorted.sort(java.util.Comparator.comparingInt(SpanInput::startCp));
        int expected = 0;
        for (SpanInput span : sorted) {
            if (span.endCp() <= span.startCp()) {
                throw ApiException.unprocessable(ErrorCodes.SEGMENT_EMPTY, "片段结束位置必须大于开始位置");
            }
            if (span.startCp() != expected) {
                String kind = span.startCp() < expected ? "重叠" : "空隙";
                throw ApiException.unprocessable(ErrorCodes.SEGMENTATION_GAP,
                        "切割片段存在" + kind + "：期望起始于 " + expected + "，实际为 " + span.startCp());
            }
            expected = span.endCp();
        }
        if (expected != length) {
            throw ApiException.unprocessable(ErrorCodes.SEGMENTATION_INCOMPLETE,
                    "切割必须完整覆盖裁判理由文本：结束于 " + expected + "，正文长度 " + length);
        }
        return sorted;
    }

    static String hashSpans(String reasonText, List<SpanInput> spans) {
        StringBuilder sb = new StringBuilder(Hashes.sha256(reasonText));
        for (SpanInput span : spans) {
            sb.append(':').append(span.startCp()).append('-').append(span.endCp());
        }
        return Hashes.sha256(sb.toString());
    }

    public List<Integer> boundaryEnds(UUID segVersionId) {
        return segmentation.segments(segVersionId).stream().map(Segment::endCp).toList();
    }

    public List<Segment> segments(UUID segVersionId) {
        return segmentation.segments(segVersionId);
    }

    public SegmentationVersion requireVersion(UUID segVersionId) {
        return segmentation.find(segVersionId)
                .orElseThrow(() -> ApiException.notFound("切割版本不存在"));
    }

    public String payloadJson(Object value) {
        return Json.write(value);
    }
}
