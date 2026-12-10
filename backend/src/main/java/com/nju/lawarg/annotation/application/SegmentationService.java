package com.nju.lawarg.annotation.application;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.annotation.domain.MetricDefinition;
import com.nju.lawarg.annotation.domain.MetricRecord;
import com.nju.lawarg.annotation.domain.Segment;
import com.nju.lawarg.annotation.domain.SegmentationVersion;
import com.nju.lawarg.annotation.infrastructure.MetricRepository;
import com.nju.lawarg.annotation.infrastructure.ReceiptRepository;
import com.nju.lawarg.annotation.infrastructure.SegmentationRepository;
import com.nju.lawarg.annotation.infrastructure.ValidityRepository;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.CodePoints;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.common.Json;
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
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

@Service
public class SegmentationService {

    public record SpanInput(int startCp, int endCp) {
    }

    public record SpanView(String segmentId, int ordinal, int startCp, int endCp, String quote) {
    }

    public record ProposalView(String segVersionId, String state, long revision, List<SpanView> spans,
                               int reasonLengthCp, String reasonText, List<String> warnings) {
    }

    public record ProposalSummary(String segVersionId, String ownerId, String ownerName, String state,
                                  long revision, int segmentCount, List<Integer> boundaryEnds) {
    }

    public record ConfirmedSegmentation(UUID segVersionId, List<Integer> boundaryEnds, List<UUID> proposalIds) {
    }

    /** Scope bounds reference the document revision; proposal boundaries start at zero in reasonText. */
    public record SegmentationComparison(UUID taskId, UUID documentRevisionId, UUID scopeId, int scopeStartCp,
                                         int scopeEndCp, String scopeHash, UUID guideVersionId, String reasonText,
                                         List<ProposalSummary> proposals, ConfirmedSegmentation confirmed) {
    }

    public record MetricView(String id, String definitionId, String definitionCode, String value,
                             String numerator, String denominator, String evidence,
                             List<String> inputIds) {
    }

    public record UnifiedResult(String unifiedId, int segmentCount, int staleObjects, String contentHash) {
    }

    private final AuthorizationPolicy auth;
    private final TaskContextPort taskContext;
    private final TaskMemberPort taskMembers;
    private final SegmentationRepository segmentation;
    private final MetricRepository metrics;
    private final ValidityRepository validity;
    private final ReceiptRepository receipts;
    private final com.nju.lawarg.common.port.UserDirectoryPort users;
    private final com.nju.lawarg.common.port.TaskPointerPort taskPointers;
    private final com.nju.lawarg.common.port.TaskLockPort taskLocks;
    private final com.nju.lawarg.common.AuditLog auditLog;

    public SegmentationService(AuthorizationPolicy auth, TaskContextPort taskContext, TaskMemberPort taskMembers,
                               SegmentationRepository segmentation, MetricRepository metrics,
                               ValidityRepository validity, ReceiptRepository receipts,
                               com.nju.lawarg.common.port.UserDirectoryPort users,
                               com.nju.lawarg.common.port.TaskPointerPort taskPointers,
                               com.nju.lawarg.common.port.TaskLockPort taskLocks,
                               com.nju.lawarg.common.AuditLog auditLog) {
        this.auth = auth;
        this.taskContext = taskContext;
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
                    CodePoints.length(ctx.reasonText()), ctx.reasonText(), List.of());
        }
        List<Segment> segments = segmentation.segments(proposal.id());
        List<SpanView> spans = segments.stream()
                .map(s -> new SpanView(s.id().toString(), s.ordinal(), s.startCp(), s.endCp(), s.quoteText()))
                .toList();
        return new ProposalView(proposal.id().toString(), proposal.state(), proposal.revision(), spans,
                CodePoints.length(ctx.reasonText()), ctx.reasonText(), List.of());
    }

    @Transactional
    public ProposalView saveProposal(UUID taskId, List<SpanInput> spans, long expectedRevision) {
        auth.requireTaskAnnotator(taskId);
        CurrentUser user = CurrentUserHolder.require();
        taskLocks.lockTask(taskId);
        TaskContext ctx = taskContext.context(taskId);
        String reason = ctx.reasonText();
        int length = CodePoints.length(reason);
        validateCoverage(spans, length);

        SegmentationVersion proposal = segmentation.findProposal(taskId, user.userId()).orElse(null);
        if (proposal != null && "SUBMITTED".equals(proposal.state())) {
            throw ApiException.conflict(ErrorCodes.PROPOSAL_SUBMITTED, "已提交的切割提案不可再修改");
        }
        long currentRevision = proposal == null ? 0 : proposal.revision();
        if (expectedRevision != currentRevision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "切割提案已在其他终端更新，请重新加载", currentRevision);
        }
        String hash = hashSpans(reason, spans);
        UUID versionId = proposal == null
                ? segmentation.insertProposal(taskId, ctx.scopeId(), user.userId(), hash)
                : proposal.id();
        if (proposal != null) {
            segmentation.updateProposal(versionId, hash);
        }
        segmentation.deleteSegments(versionId);
        int ordinal = 1;
        List<SpanView> views = new ArrayList<>();
        for (SpanInput span : spans) {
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
                length, reason, List.of());
    }

    @Transactional
    public Map<String, Object> submitProposal(UUID taskId, long revision, UUID operationId) {
        auth.requireTaskAnnotator(taskId);
        CurrentUser user = CurrentUserHolder.require();
        taskLocks.lockTask(taskId);
        taskContext.context(taskId);
        SegmentationVersion proposal = segmentation.findProposal(taskId, user.userId())
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.NO_PROPOSAL, "尚未保存切割提案"));
        String requestHash = Hashes.sha256("submit-proposal:" + proposal.id() + ":" + revision);
        var existing = receipts.find(user.userId(), "TASK", taskId, operationId);
        if (!existing.isEmpty()) {
            if (!existing.get(0).requestHash().equals(requestHash)) {
                throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "同一操作键用于了不同载荷");
            }
            return Map.of("proposalId", existing.get(0).resultId().toString(), "state",
                    segmentation.find(proposal.id()).map(SegmentationVersion::state).orElse("SUBMITTED"));
        }
        if (proposal.revision() != revision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "切割提案已更新，请重新加载", proposal.revision());
        }
        TaskContext ctx = taskContext.context(taskId);
        validateCoverage(segmentation.segments(proposal.id()).stream()
                .map(s -> new SpanInput(s.startCp(), s.endCp())).toList(),
                CodePoints.length(ctx.reasonText()));
        segmentation.markSubmitted(proposal.id());
        receipts.insert(user.userId(), "TASK", taskId, operationId, requestHash, proposal.id(),
                "SEGMENTATION_PROPOSAL");
        return Map.of("proposalId", proposal.id().toString(), "state", "SUBMITTED");
    }

    /** 统一切割的只读片段列表；已发布的 DEMO 示范对所有登录用户开放，用于学习与教学建课。 */
    public List<SpanView> unifiedSegments(UUID taskId) {
        TaskContext ctx = taskContext.context(taskId);
        boolean publishedDemo = "DEMO".equals(ctx.kind()) && "PUBLISHED".equals(ctx.demoState());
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

    public List<ProposalSummary> listProposals(UUID taskId) {
        auth.requireTaskAdjudicator(taskId);
        return submittedProposalSummaries(taskId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SegmentationComparison segmentationComparison(UUID taskId) {
        auth.requireTaskAdjudicator(taskId);
        TaskContext ctx = taskContext.context(taskId);
        UUID active = ctx.activeSegId();
        ConfirmedSegmentation confirmed = active == null ? null
                : new ConfirmedSegmentation(active, segmentation.boundaryEnds(active), segmentation.sources(active));
        return new SegmentationComparison(taskId, ctx.documentRevisionId(), ctx.scopeId(), ctx.scopeStartCp(),
                ctx.scopeEndCp(), ctx.scopeHash(), ctx.guideVersionId(), ctx.reasonText(),
                submittedProposalSummaries(taskId), confirmed);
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

    public List<MetricDefinition> definitions() {
        auth.requireAuthenticated();
        return metrics.listDefinitions();
    }

    @Transactional
    public MetricView recordMetric(UUID taskId, UUID definitionId, List<UUID> proposalIds,
                                   BigDecimal claimedValue, String evidence) {
        auth.requireTaskAdjudicator(taskId);
        CurrentUser actor = CurrentUserHolder.require();
        TaskContext ctx = taskContext.context(taskId);
        MetricDefinition definition = metrics.findDefinition(definitionId)
                .orElseThrow(() -> ApiException.notFound("指标口径不存在"));
        if (!definition.confirmed()) {
            throw ApiException.conflict(ErrorCodes.METRIC_NOT_READY,
                    "指标口径尚未确认，不能用于正式统一确认（可先保存提案与比对内容）");
        }
        if (proposalIds == null || new LinkedHashSet<>(proposalIds).size() < 2) {
            throw ApiException.unprocessable(ErrorCodes.INSUFFICIENT_INPUT, "一致性指标至少需要两份独立提案");
        }
        List<UUID> ids = List.copyOf(new LinkedHashSet<>(proposalIds));
        for (UUID id : ids) {
            SegmentationVersion p = segmentation.find(id)
                    .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.STALE_INPUT, "提案不存在: " + id));
            if (!p.taskId().equals(taskId) || !"SUBMITTED".equals(p.state())) {
                throw ApiException.conflict(ErrorCodes.STALE_INPUT, "提案未提交或不属于本任务");
            }
        }
        List<List<Integer>> boundaries = new ArrayList<>();
        Set<UUID> owners = new LinkedHashSet<>();
        for (UUID id : ids) {
            SegmentationVersion p = segmentation.find(id).orElseThrow();
            owners.add(p.ownerId());
            List<Integer> ends = new ArrayList<>();
            ends.add(0);
            ends.addAll(segmentation.segments(id).stream().map(Segment::endCp).toList());
            boundaries.add(ends);
        }
        if (owners.size() < 2) {
            throw ApiException.unprocessable(ErrorCodes.INSUFFICIENT_INPUT, "至少需要两名不同账号的独立提案");
        }
        BigDecimal computed = boundaryAgreement(boundaries);
        if (claimedValue != null
                && claimedValue.setScale(6, RoundingMode.HALF_UP).compareTo(computed) != 0) {
            throw ApiException.unprocessable(ErrorCodes.METRIC_MISMATCH,
                    "登记值与服务端按已确认口径重算的结果不一致");
        }
        BigDecimal numerator = null;
        BigDecimal denominator = null;
        if (boundaries.size() == 2) {
            Set<Integer> a = new TreeSet<>(boundaries.get(0));
            Set<Integer> b = new TreeSet<>(boundaries.get(1));
            Set<Integer> inter = new TreeSet<>(a);
            inter.retainAll(b);
            Set<Integer> union = new TreeSet<>(a);
            union.addAll(b);
            numerator = BigDecimal.valueOf(inter.size());
            denominator = BigDecimal.valueOf(union.size());
        }
        UUID recordId = UUID.randomUUID();
        metrics.insertRecord(recordId, taskId, definitionId, ids.stream().map(UUID::toString).toList(),
                ctx.scopeHash(), numerator, denominator, computed, evidence == null ? "" : evidence, actor.userId(),
                definition.confirmed());
        return new MetricView(recordId.toString(), definitionId.toString(), definition.versionCode(),
                computed.toPlainString(), numerator == null ? null : numerator.toPlainString(),
                denominator == null ? null : denominator.toPlainString(), evidence, ids.stream().map(UUID::toString).toList());
    }

    public List<MetricView> listMetrics(UUID taskId) {
        auth.requireTaskRead(taskId);
        List<MetricView> out = new ArrayList<>();
        for (MetricRecord r : metrics.records(taskId)) {
            String code = metrics.findDefinition(r.definitionId()).map(MetricDefinition::versionCode).orElse("?");
            out.add(new MetricView(r.id().toString(), r.definitionId().toString(), code,
                    r.value() == null ? null : r.value().toPlainString(),
                    r.numerator() == null ? null : r.numerator().toPlainString(),
                    r.denominator() == null ? null : r.denominator().toPlainString(),
                    r.evidence(), r.inputIds()));
        }
        return out;
    }

    /**
     * 边界一致率：边界点集合的 Jaccard 系数，多名标注员取两两平均值。
     * 该口径由 MetricDefinition 版本化登记；此处只执行已登记的公式。
     */
    public static BigDecimal boundaryAgreement(List<List<Integer>> boundaries) {
        if (boundaries.size() < 2) {
            return BigDecimal.ZERO;
        }
        BigDecimal sum = BigDecimal.ZERO;
        int pairs = 0;
        for (int i = 0; i < boundaries.size(); i++) {
            for (int j = i + 1; j < boundaries.size(); j++) {
                Set<Integer> a = new TreeSet<>(boundaries.get(i));
                Set<Integer> b = new TreeSet<>(boundaries.get(j));
                Set<Integer> inter = new TreeSet<>(a);
                inter.retainAll(b);
                Set<Integer> union = new TreeSet<>(a);
                union.addAll(b);
                sum = sum.add(BigDecimal.valueOf(inter.size())
                        .divide(BigDecimal.valueOf(union.size()), 8, RoundingMode.HALF_UP));
                pairs++;
            }
        }
        return sum.divide(BigDecimal.valueOf(pairs), 6, RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------ 统一切割

    @Transactional
    public UnifiedResult confirmUnified(UUID taskId, List<UUID> proposalIds, List<SpanInput> spans,
                                        UUID metricId, String reason, UUID operationId) {
        auth.requireTaskAdjudicator(taskId);
        CurrentUser actor = CurrentUserHolder.require();
        taskLocks.lockTask(taskId);
        if (operationId == null) {
            throw ApiException.invalid(ErrorCodes.MISSING_OPERATION_ID, "统一切割确认必须携带 operationId");
        }
        // Hash only request content, never mutable task state. Record fields have stable ordering.
        record UnifiedRequest(List<UUID> proposalIds, List<SpanInput> spans, UUID metricId, String reason) { }
        String requestHash = Hashes.sha256(Json.write(new UnifiedRequest(proposalIds, spans, metricId, reason)));
        var previous = receipts.find(actor.userId(), "UNIFIED", taskId, operationId);
        if (!previous.isEmpty()) {
            var receipt = previous.get(0);
            if (!receipt.requestHash().equals(requestHash)) {
                throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "同一操作编号不能用于不同的统一切割请求");
            }
            return Json.read(receipt.responseBody(), UnifiedResult.class);
        }
        TaskContext ctx = taskContext.context(taskId);
        String reasonText = ctx.reasonText();
        int length = CodePoints.length(reasonText);
        validateCoverage(spans, length);

        if (proposalIds == null || proposalIds.isEmpty()) {
            throw ApiException.unprocessable(ErrorCodes.MISSING_SOURCE, "统一切割必须引用真实独立提案");
        }
        List<UUID> ids = List.copyOf(new LinkedHashSet<>(proposalIds));
        Set<UUID> owners = new LinkedHashSet<>();
        for (UUID id : ids) {
            SegmentationVersion p = segmentation.find(id)
                    .orElseThrow(() -> ApiException.conflict(ErrorCodes.STALE_INPUT, "提案不存在: " + id));
            if (!p.taskId().equals(taskId) || !"SUBMITTED".equals(p.state())) {
                throw ApiException.conflict(ErrorCodes.STALE_INPUT, "提案未提交或不属于本任务");
            }
            owners.add(p.ownerId());
        }

        if ("FORMAL".equals(ctx.kind())) {
            List<UUID> annotators = taskMembers.activeAnnotatorIds(taskId);
            if (annotators.size() < 2) {
                throw ApiException.conflict(ErrorCodes.INSUFFICIENT_ANNOTATORS,
                        "正式任务需要至少两名不同账号的独立标注员");
            }
            if (owners.size() < 2) {
                throw ApiException.conflict(ErrorCodes.INSUFFICIENT_INDEPENDENT_PROPOSALS,
                        "统一切割必须基于两名不同账号的真实已提交提案");
            }
            if (metricId == null) {
                throw ApiException.conflict(ErrorCodes.METRIC_NOT_READY, "正式统一确认需要已确认的一致性指标记录");
            }
            MetricRecord record = metrics.findRecord(metricId)
                    .orElseThrow(() -> ApiException.conflict(ErrorCodes.METRIC_NOT_READY, "一致性指标记录不存在"));
            MetricDefinition definition = metrics.findDefinition(record.definitionId())
                    .orElseThrow(() -> ApiException.conflict(ErrorCodes.METRIC_NOT_READY, "指标口径不存在"));
            if (!definition.confirmed() || !record.confirmed()) {
                throw ApiException.conflict(ErrorCodes.METRIC_NOT_READY, "指标口径尚未确认");
            }
            if (!record.taskId().equals(taskId)) {
                throw ApiException.conflict(ErrorCodes.STALE_INPUT, "指标记录不属于本任务");
            }
            Set<String> recordInputs = new java.util.LinkedHashSet<>(record.inputIds());
            Set<String> requested = new java.util.LinkedHashSet<>(ids.stream().map(UUID::toString).toList());
            if (!recordInputs.equals(requested)) {
                throw ApiException.conflict(ErrorCodes.STALE_INPUT, "指标记录未绑定本次实际提案");
            }
            if (record.value() == null || record.value().compareTo(new BigDecimal("0.80")) <= 0) {
                throw ApiException.stale(ErrorCodes.BELOW_THRESHOLD,
                        "切割一致性必须严格大于 80% 才能确认统一切割", ctx.revision());
            }
        }

        String hash = hashSpans(reasonText, spans);
        UUID unifiedId = segmentation.insertUnified(taskId, ctx.scopeId(), actor.userId(), hash);
        int ordinal = 1;
        for (SpanInput span : spans) {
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
        var result = new UnifiedResult(unifiedId.toString(), spans.size(), stale, hash);
        receipts.insert(actor.userId(), "UNIFIED", taskId, operationId, requestHash, unifiedId,
                "UNIFIED_SEGMENTATION", Json.write(result));
        return result;
    }

    // ------------------------------------------------------------ 校验

    public static void validateCoverage(List<SpanInput> spans, int length) {
        if (spans == null || spans.isEmpty()) {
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
