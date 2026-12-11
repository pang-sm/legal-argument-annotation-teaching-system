package com.nju.lawarg.export.application;

import com.nju.lawarg.common.ErrorCodes;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nju.lawarg.annotation.application.AnnotationService;
import com.nju.lawarg.annotation.application.SegmentationService;
import com.nju.lawarg.annotation.infrastructure.ReceiptRepository;
import com.nju.lawarg.common.port.ResultEvidencePort;
import com.nju.lawarg.common.port.ScopeReadPort;
import com.nju.lawarg.common.port.TaskLockPort;
import com.nju.lawarg.argument.application.ExpressionFormatter;
import com.nju.lawarg.argument.application.RelationValidator;
import com.nju.lawarg.argument.application.ValidationResult;
import com.nju.lawarg.argument.domain.ArgumentPayload;
import com.nju.lawarg.argument.domain.IdentityGroup;
import com.nju.lawarg.argument.domain.NormalizedRelations;
import com.nju.lawarg.argument.domain.RelationKind;
import com.nju.lawarg.argument.graph.GraphProjector;
import com.nju.lawarg.argument.graph.GraphView;
import com.nju.lawarg.argument.graph.SvgRenderer;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.common.Json;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.common.port.FileStore;
import com.nju.lawarg.common.port.SnapshotReadPort;
import com.nju.lawarg.common.port.TaskContext;
import com.nju.lawarg.common.port.TaskContextPort;
import com.nju.lawarg.export.infrastructure.ExportRepository;
import com.nju.lawarg.guide.application.GuideService;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.application.CurrentUserHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class ExportService {

    public record ResultBundle(ObjectNode json, String svg, GraphView graph, boolean valid,
                               List<ValidationResult.Issue> warnings) {
    }

    public record ExportResult(String exportId, String fileId, String format, String contentHash,
                               String originalName) {
    }

    public record ExportRecordView(String id, String format, String state, String snapshotId,
                                   String fileId, String contentHash, String errorCode, String createdAt, String requestedBy,
                                   String sourceKind, UUID guideVersionId, UUID segVersionId) {
    }

    private final AuthorizationPolicy auth;
    private final TaskContextPort taskContext;
    private final GuideService guides;
    private final AnnotationService annotations;
    private final SegmentationService segmentation;
    private final ExportRepository exports;
    private final RelationValidator validator;
    private final ExpressionFormatter formatter;
    private final GraphProjector projector;
    private final SvgRenderer svgRenderer;
    private final FileStore files;
    private final TaskLockPort taskLocks;
    private final ResultEvidencePort evidence;
    private final ScopeReadPort scopes;
    private final com.nju.lawarg.common.AuditLog auditLog;
    private final ReceiptRepository receipts;

    public ExportService(AuthorizationPolicy auth, TaskContextPort taskContext, GuideService guides,
                         AnnotationService annotations, SegmentationService segmentation,
                         ExportRepository exports,
                         RelationValidator validator, ExpressionFormatter formatter,
                         GraphProjector projector, SvgRenderer svgRenderer, FileStore files,
                         TaskLockPort taskLocks, ResultEvidencePort evidence, ScopeReadPort scopes,
                               com.nju.lawarg.common.AuditLog auditLog, ReceiptRepository receipts) {
        this.auth = auth;
        this.taskContext = taskContext;
        this.guides = guides;
        this.annotations = annotations;
        this.segmentation = segmentation;
        this.exports = exports;
        this.validator = validator;
        this.formatter = formatter;
        this.projector = projector;
        this.svgRenderer = svgRenderer;
        this.files = files;
        this.taskLocks = taskLocks;
        this.evidence = evidence;
        this.scopes = scopes;
        this.auditLog = auditLog;
        this.receipts = receipts;
    }

    // ------------------------------------------------------------ 结果视图

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public ResultBundle result(UUID taskId, UUID snapshotId) {
        CurrentUser user = CurrentUserHolder.require();
        TaskContext ctx = taskContext.context(taskId);
        SnapshotReadPort.SnapshotView snapshot = authorizedSnapshot(taskId, snapshotId, ctx);
        GuideRuleSet guide = guides.ruleSet(snapshot.guideVersionId());

        Map<String, String> labels = new LinkedHashMap<>();
        for (var e : snapshot.elements()) {
            labels.put(e.segmentId(), e.labelCode());
        }
        ArgumentPayload payload = toPayload(snapshot);
        ValidationResult validation = validator.validate(payload, guide, labels, true, false);
        var segments = segmentation.segments(snapshot.segVersionId());
        Map<String, Integer> ordinals = new HashMap<>();
        for (var s : segments) {
            ordinals.put(s.id().toString(), s.ordinal());
        }
        java.util.function.Function<String, String> labeler = id -> {
            Integer o = ordinals.get(id);
            return o == null ? "?" : "P" + o;
        };
        GraphView graph = projector.project(validation.normalized(), labeler, ordinals::get);
        List<String> expressions = formatter.formatRoots(validation.normalized(), labeler, ordinals::get);

        boolean current = snapshot.segVersionId().equals(ctx.activeSegId()) && switch (snapshot.sourceKind()) {
            case "FINAL" -> snapshot.snapshotId().equals(ctx.currentFinalId());
            case "DEMO" -> snapshot.snapshotId().equals(ctx.publishedDemoId());
            default -> true;
        };
        boolean valid = validation.ok() && snapshot.valid() && current;
        var identities = IdentityGroup.representatives(validation.normalized(), ordinals::get);
        ObjectNode json = buildJson(ctx, snapshot, guide, segments, expressions, user, validation, valid, identities);
        if (!identities.segments().isEmpty()) {
            json.set("identityRepresentatives", Json.mapper().valueToTree(identities.segments()));
            json.set("identityRelationRepresentatives", Json.mapper().valueToTree(identities.relations()));
        }
        var roles = com.nju.lawarg.argument.application.PropositionRoles.derive(validation.normalized(), ordinals::get);
        if (!roles.isEmpty()) json.set("propositionRoles", Json.mapper().valueToTree(roles));
        Map<String, String> svgMetadata = new LinkedHashMap<>(Map.of(
                "snapshotId", snapshot.snapshotId().toString(),
                "guideVersionId", snapshot.guideVersionId().toString(),
                "segVersionId", snapshot.segVersionId().toString(),
                "scopeId", json.path("reasonScope").path("scopeId").asText(),
                "documentRevisionId", json.path("documentRevision").path("revisionId").asText(),
                "contentHash", snapshot.contentHash()));
        svgMetadata.put("sourceKind", snapshot.sourceKind());
        JsonNode redaction = json.path("documentRevision").path("redaction");
        svgMetadata.put("redactionApplied", redaction.path("applied").asText());
        if (redaction.path("applied").asBoolean()) {
            svgMetadata.put("redactionScope", redaction.path("scope").asText());
            svgMetadata.put("redactionNote", redaction.path("note").asText());
        }
        JsonNode round = json.path("provenance").path("comparisonRound");
        if (round.isObject()) {
            svgMetadata.put("comparisonRoundId", round.path("id").asText());
            svgMetadata.put("comparisonRoundRevision", round.path("revision").asText());
            if (round.has("sources")) {
                List<String> snapshotIds = new ArrayList<>();
                round.path("sources").forEach(source -> snapshotIds.add(source.path("snapshotId").asText()));
                svgMetadata.put("comparisonSourceSnapshotIds", String.join(",", snapshotIds));
            }
        }
        String svg = graph.nodes().isEmpty() ? "" : svgRenderer.render(graph, svgMetadata);
        return new ResultBundle(json, svg, graph, valid, validation.warnings());
    }

    // ------------------------------------------------------------ 导出

    @Transactional
    public ExportResult export(UUID taskId, UUID snapshotId, String format, UUID operationId) {
        CurrentUser user = CurrentUserHolder.require();
        String fmt = format == null ? "" : format.toUpperCase();
        if (!"JSON".equals(fmt) && !"SVG".equals(fmt)) {
            throw ApiException.unsupportedMedia("仅支持 JSON 与 SVG 导出，Excel/PNG/JPG 未实现");
        }
        taskLocks.lockTask(taskId);
        String requestHash = Hashes.sha256(snapshotId + "|" + fmt);
        if (operationId != null) {
            authorizedSnapshot(taskId, snapshotId, taskContext.context(taskId));
            var previous = receipts.find(user.userId(), "EXPORT", taskId, operationId);
            if (!previous.isEmpty()) {
                var receipt = previous.getFirst();
                if (!receipt.requestHash().equals(requestHash)) {
                    throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "此操作键已用于其他导出");
                }
                ExportResult response = Json.read(receipt.responseBody(), ExportResult.class);
                downloadFile(UUID.fromString(response.fileId()));
                return response;
            }
        }
        ResultBundle bundle = result(taskId, snapshotId);
        if (!bundle.valid()) {
            throw ApiException.conflict(ErrorCodes.STALE_RESULT, "所选快照已失效或未通过结构校验，请查阅当前有效成果");
        }
        byte[] bytes;
        String contentType;
        String extension;
        if ("JSON".equals(fmt)) {
            try {
                bytes = Json.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(bundle.json())
                        .getBytes(StandardCharsets.UTF_8);
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new IllegalStateException("JSON 序列化失败", e);
            }
            contentType = "application/json";
            extension = "json";
        } else {
            if (bundle.svg() == null || bundle.svg().isBlank()) {
                throw ApiException.unprocessable(ErrorCodes.NO_GRAPH, "当前结果没有关系结构，无法导出 SVG");
            }
            bytes = bundle.svg().getBytes(StandardCharsets.UTF_8);
            contentType = "image/svg+xml";
            extension = "svg";
        }
        String hash = Hashes.sha256(bytes);
        String name = "result-" + taskId + "-" + snapshotId + "." + extension;
        FileStore.StoredFile stored = files.store(bytes, name, contentType, user.userId());
        UUID exportId = UUID.randomUUID();
        exports.insert(exportId, taskId, snapshotId, fmt, user.userId(), "SUCCESS", stored.id(), hash, null,
                ("JSON".equals(fmt) && bundle.json().path("segmentation").has("proposalSources"))
                        || ("SVG".equals(fmt) && bundle.json().path("provenance").path("comparisonRound").has("sources")));
        auditLog.record(user.userId(), "RESULT_EXPORTED", "EXPORT_RECORD", exportId, operationId,
                java.util.Map.of("format", fmt, "snapshotId", snapshotId.toString()));
        var response = new ExportResult(exportId.toString(), stored.id().toString(), fmt, hash, name);
        if (operationId != null) {
            receipts.insert(user.userId(), "EXPORT", taskId, operationId, requestHash, exportId, "EXPORT", Json.write(response));
        }
        return response;
    }

    public FileStore.StoredFile downloadFile(UUID fileId) {
        CurrentUserHolder.require();
        var record = exports.findByFileId(fileId)
                .orElseThrow(() -> ApiException.notFound("文件不存在"));
        if (!"SUCCESS".equals(record.state())) {
            throw ApiException.notFound("文件不存在");
        }
        // Download must enforce the same snapshot-level policy as the result endpoint.
        authorizedSnapshot(record.taskId(), record.snapshotId(), taskContext.context(record.taskId()));
        if (record.adjudicatorOnly()) auth.requireTaskAdjudicator(record.taskId());
        if (evidence.validityHistory(record.snapshotId()).stream()
                .anyMatch(event -> "COMPARISON_SOURCE_INVALID".equals(event.reasonCode()))) {
            throw ApiException.conflict(ErrorCodes.STALE_RESULT, "冻结来源已失效，相关文件停止下载");
        }
        return files.meta(fileId);
    }

    public byte[] downloadBytes(UUID fileId) {
        downloadFile(fileId);
        return files.load(fileId);
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public PageView<ExportRecordView> records(UUID taskId, UUID snapshotId, String format, String state, PageRequest page) {
        boolean adjudicator = auth.requireTaskRead(taskId).canAdjudicate();
        if (format != null && !List.of("JSON", "SVG").contains(format)) {
            throw ApiException.unprocessable("INVALID_EXPORT_FORMAT", "未知导出格式");
        }
        if (state != null && !List.of("PENDING", "SUCCESS", "FAILED").contains(state)) {
            throw ApiException.unprocessable("INVALID_EXPORT_STATE", "未知导出状态");
        }
        List<ExportRecordView> out = new ArrayList<>();
        for (var r : exports.listForTask(taskId)) {
            if (r.adjudicatorOnly() && !adjudicator) continue;
            if (snapshotId != null && !snapshotId.equals(r.snapshotId())) continue;
            if (format != null && !format.equals(r.format())) continue;
            if (state != null && !state.equals(r.state())) continue;
            SnapshotReadPort.SnapshotView source;
            try {
                source = annotations.getAuthorized(taskId, r.snapshotId());
            } catch (ApiException ex) {
                if (ex.status().value() == 404 || ex.status().value() == 403) {
                    continue;
                }
                throw ex;
            }
            out.add(new ExportRecordView(r.id().toString(), r.format(), r.state(),
                    r.snapshotId().toString(), r.fileId() == null ? null : r.fileId().toString(), r.contentHash(),
                    r.errorCode(), r.createdAt(), r.requestedBy().toString(), source.sourceKind(),
                    source.guideVersionId(), source.segVersionId()));
        }
        return PageView.of(page, out.stream().skip(page.offset()).limit(page.pageSize()).toList(), out.size());
    }

    // ------------------------------------------------------------ 组装

    private SnapshotReadPort.SnapshotView authorizedSnapshot(UUID taskId, UUID snapshotId, TaskContext ctx) {
        auth.requireAuthenticated();
        if ("DEMO".equals(ctx.kind()) && snapshotId.equals(ctx.publishedDemoId())) {
            var snapshot = annotations.load(taskId, snapshotId);
            if ("DEMO".equals(snapshot.sourceKind()) && snapshot.valid()) {
                return snapshot;
            }
        }
        return annotations.getAuthorized(taskId, snapshotId);
    }

    private ArgumentPayload toPayload(SnapshotReadPort.SnapshotView snapshot) {
        List<ArgumentPayload.ElementInput> elements = new ArrayList<>();
        for (var e : snapshot.elements()) {
            elements.add(new ArgumentPayload.ElementInput(e.segmentId(), e.labelCode(), e.propositionText()));
        }
        List<ArgumentPayload.RelationNodeInput> nodes = new ArrayList<>();
        for (var n : snapshot.relationNodes()) {
            List<ArgumentPayload.ArgInput> args = new ArrayList<>();
            for (var a : n.args()) {
                args.add(new ArgumentPayload.ArgInput(a.relationRef() ? null : a.segmentOrRelationId(),
                        a.relationRef() ? a.segmentOrRelationId() : null));
            }
            nodes.add(new ArgumentPayload.RelationNodeInput(n.nodeId(), n.kind(), args));
        }
        return new ArgumentPayload(ArgumentPayload.currentSchemaVersion(), elements, nodes, snapshot.roots());
    }

    private static void writeRelationArgs(ArrayNode target, List<NormalizedRelations.Arg> arguments) {
        for (var source : arguments) {
            ObjectNode arg = target.addObject();
            if (source instanceof NormalizedRelations.NodeArg child) {
                arg.put("relationId", child.nodeId());
            } else if (source instanceof NormalizedRelations.SegmentArg segment) {
                arg.put("segmentId", segment.segmentId());
            }
        }
    }

    private ObjectNode buildJson(TaskContext ctx, SnapshotReadPort.SnapshotView snapshot,
                                 GuideRuleSet guide, List<com.nju.lawarg.annotation.domain.Segment> segments,
                                 List<String> expressions, CurrentUser user, ValidationResult validation, boolean valid,
                                 IdentityGroup.Representatives identities) {
        ObjectNode root = Json.object();
        root.put("schemaVersion", "1.0");
        root.put("offsetUnit", "UNICODE_CODE_POINT");

        var segmentationVersion = evidence.segmentation(snapshot.segVersionId());
        var bound = scopes.evidence(segmentationVersion.scopeId());
        var reason = bound.scope();
        ObjectNode document = root.putObject("document");
        document.put("documentId", reason.documentId().toString());
        document.put("documentType", reason.documentType());
        document.put("title", reason.documentTitle());
        document.put("answerPublic", reason.answerPublic());
        document.put("sourceUri", bound.sourceUri());
        document.set("caseMetadata", bound.caseMetadata());
        ObjectNode revision = root.putObject("documentRevision");
        revision.put("taskScopeId", reason.scopeId().toString());
        revision.put("revisionId", bound.revisionId().toString());
        revision.put("revisionNo", bound.revisionNo());
        revision.put("textHash", bound.textHash());
        revision.set("redaction", Json.mapper().valueToTree(bound.redaction()));
        revision.put("textLengthCp", com.nju.lawarg.common.CodePoints.length(reason.frozenText()));

        ObjectNode scope = root.putObject("reasonScope");
        scope.put("scopeId", reason.scopeId().toString());
        scope.put("documentRevisionId", bound.revisionId().toString());
        scope.put("startCp", reason.startCp());
        scope.put("endCp", reason.endCp());
        scope.put("scopeHash", reason.scopeHash());
        scope.put("confirmedAt", bound.confirmedAt().toString());

        ObjectNode guideNode = root.putObject("guide");
        guideNode.put("versionId", guide.versionId().toString());
        guideNode.put("versionCode", guide.versionCode());

        ObjectNode seg = root.putObject("segmentation");
        seg.put("segVersionId", snapshot.segVersionId().toString());
        boolean canInspectSources = auth.currentTaskAccess(ctx.taskId()).canAdjudicate();
        if (canInspectSources) {
            seg.set("proposalSources", Json.mapper().valueToTree(evidence.proposalSources(snapshot.segVersionId())));
        }
        seg.put("contentHash", segmentationVersion.contentHash());
        seg.set("confirmedBy", Json.mapper().valueToTree(segmentationVersion.confirmedBy()));
        seg.set("parentId", Json.mapper().valueToTree(segmentationVersion.parentId()));
        ArrayNode segs = seg.putArray("segments");
        for (var s : segments) {
            ObjectNode item = segs.addObject();
            item.put("segmentId", s.id().toString());
            item.put("ordinal", s.ordinal());
            item.put("startCp", reason.startCp() + s.startCp());
            item.put("endCp", reason.startCp() + s.endCp());
            item.put("quote", s.quoteText());
        }

        ArrayNode elements = root.putArray("elements");
        for (var e : snapshot.elements()) {
            ObjectNode item = elements.addObject();
            item.put("segmentId", e.segmentId());
            item.put("labelCode", e.labelCode());
            item.put("baseType", guide.baseTypeOf(e.labelCode()));
            item.put("isProposition", guide.isProposition(e.labelCode()));
            if (e.propositionText() != null) {
                item.put("propositionText", e.propositionText());
            }
        }

        ArrayNode nodes = root.putArray("relationNodes");
        for (var n : snapshot.relationNodes()) {
            ObjectNode item = nodes.addObject();
            item.put("id", n.nodeId());
            item.put("kind", n.kind());
            List<NormalizedRelations.Arg> raw = n.args().stream().<NormalizedRelations.Arg>map(a -> a.relationRef()
                    ? new NormalizedRelations.NodeArg(a.segmentOrRelationId())
                    : new NormalizedRelations.SegmentArg(a.segmentOrRelationId())).toList();
            var normalized = RelationKind.I.name().equals(n.kind()) ? raw : raw.stream().map(identities::project).toList();
            if (RelationKind.J.name().equals(n.kind())) normalized = normalized.stream().distinct().toList();
            writeRelationArgs(item.putArray("args"), normalized);
            if (!normalized.equals(raw)) {
                writeRelationArgs(item.putArray("originalArgs"), raw);
            }
        }
        ArrayNode roots = root.putArray("roots");
        snapshot.roots().forEach(roots::add);
        ArrayNode expr = root.putArray("expressions");
        expressions.forEach(expr::add);

        ObjectNode provenance = root.putObject("provenance");
        provenance.put("sourceKind", snapshot.sourceKind());
        provenance.put("snapshotId", snapshot.snapshotId().toString());
        provenance.put("contentHash", snapshot.contentHash());
        if (snapshot.ownerId() != null) {
            provenance.put("ownerId", snapshot.ownerId().toString());
            provenance.set("sourceDraftRevision", Json.mapper().valueToTree(
                    evidence.sourceDraftRevision(ctx.taskId(), snapshot.snapshotId())));
        }
        provenance.put("taskId", ctx.taskId().toString());
        provenance.put("taskKind", ctx.kind());
        provenance.put("submittedAt", snapshot.submittedAt().toString());
        ObjectNode status = root.putObject("validity");
        status.put("valid", valid);
        var history = evidence.validityHistory(snapshot.snapshotId());
        status.set("events", Json.mapper().valueToTree(history));
        if (!history.isEmpty()) {
            var latest = history.get(history.size() - 1);
            status.put("recordedState", latest.state());
            status.put("reasonCode", latest.reasonCode());
            status.set("basisId", Json.mapper().valueToTree(latest.basisId()));
        }
        if ("FINAL".equals(snapshot.sourceKind())
                || ("DEMO".equals(snapshot.sourceKind()) && snapshot.ownerId() == null && canInspectSources)) {
            var finalization = evidence.finalEvidence(snapshot.snapshotId());
            var round = evidence.comparisonEvidence(snapshot.snapshotId(), canInspectSources);
            if (round != null) {
                ObjectNode roundNode = provenance.putObject("comparisonRound");
                roundNode.put("id", round.id().toString());
                roundNode.put("revision", round.revision());
                roundNode.put("sourceCount", round.sourceCount());
                if (canInspectSources) roundNode.set("sources", Json.mapper().valueToTree(round.sources()));
            }
            provenance.set("decisionIds", finalization.decisionIds());
            provenance.set("finalizedBy", Json.mapper().valueToTree(finalization.finalizedBy()));
            provenance.set("previousFinalSnapshotId", Json.mapper().valueToTree(finalization.previousSnapshotId()));
            status.set("replacementSnapshotId", Json.mapper().valueToTree(finalization.replacementId()));
            if (canInspectSources) {
                provenance.put("historyCaptured", finalization.decisionBoundary() != null);
                provenance.set("decisions", Json.mapper().valueToTree(evidence.decisions(snapshot.snapshotId(),
                        ctx.taskId(), snapshot.segVersionId(), finalization.decisionBoundary())));
                provenance.set("reviews", finalization.reviews());
            }
        }
        provenance.put("requestedBy", user.userId().toString());
        provenance.put("exportedAt", java.time.Instant.now().toString());

        ArrayNode warnings = root.putArray("warnings");
        for (var w : validation.warnings()) {
            ObjectNode item = warnings.addObject();
            item.put("code", w.code());
            item.put("message", w.message());
            item.put("guideSection", w.guideSection());
        }
        return root;
    }

}
