package com.nju.lawarg.adjudication.application;

import com.nju.lawarg.adjudication.infrastructure.AdjudicationRepository;
import com.nju.lawarg.adjudication.infrastructure.ComparisonRoundRepository;
import com.nju.lawarg.adjudication.infrastructure.ComparisonRoundRepository.Candidate;
import com.nju.lawarg.adjudication.infrastructure.ComparisonRoundRepository.HistoricalSubmission;
import com.nju.lawarg.adjudication.infrastructure.ComparisonRoundRepository.Member;
import com.nju.lawarg.adjudication.infrastructure.ComparisonRoundRepository.Round;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.annotation.application.AnnotationService;
import com.nju.lawarg.argument.domain.ArgumentPayload;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.CodePoints;
import com.nju.lawarg.common.AuditLog;
import com.nju.lawarg.common.ErrorCodes;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.common.Json;
import com.nju.lawarg.common.port.TaskContext;
import com.nju.lawarg.common.port.TaskContextPort;
import com.nju.lawarg.common.port.TaskLockPort;
import com.nju.lawarg.common.port.TaskPointerPort;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUserHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ComparisonRoundService {
    public record RoundView(UUID id, long revision, String state, UUID segVersionId, UUID guideVersionId,
                            UUID baseFinalSnapshotId, List<Member> members) {}

    public record RoundList(RoundView currentRound, List<Candidate> candidates, List<RoundView> history,
                            List<HistoricalSubmission> historicalSubmissions,
                            int newerSubmissionCount, long taskRevision) {}

    private final ComparisonRoundRepository rounds;
    private final AdjudicationRepository adjudication;
    private final AnnotationService annotations;
    private final AuthorizationPolicy auth;
    private final TaskContextPort tasks;
    private final TaskLockPort locks;
    private final TaskPointerPort pointers;
    private final OperationReceipts receipts;
    private final AuditLog audit;

    public ComparisonRoundService(ComparisonRoundRepository rounds, AdjudicationRepository adjudication,
                                  AnnotationService annotations, AuthorizationPolicy auth,
                                  TaskContextPort tasks, TaskLockPort locks, TaskPointerPort pointers,
                                  OperationReceipts receipts, AuditLog audit) {
        this.rounds = rounds;
        this.adjudication = adjudication;
        this.annotations = annotations;
        this.auth = auth;
        this.tasks = tasks;
        this.locks = locks;
        this.pointers = pointers;
        this.receipts = receipts;
        this.audit = audit;
    }

    @Transactional
    public RoundList list(UUID taskId) {
        auth.requireTaskAdjudicator(taskId);
        locks.lockTask(taskId);
        auth.requireTaskAdjudicator(taskId);
        TaskContext task = tasks.context(taskId);
        Round current = rounds.current(taskId);
        UUID roundId = current == null ? null : current.id();
        return new RoundList(current == null ? null : view(current),
                formal(task) ? rounds.candidates(task) : List.of(),
                rounds.previous(taskId).stream().map(this::view).toList(), rounds.history(taskId, roundId),
                roundId == null ? 0 : rounds.newerSubmissionCount(roundId), task.revision());
    }

    @Transactional
    public RoundView freeze(UUID taskId, List<UUID> snapshotIds, long expectedRevision, UUID operationId) {
        auth.requireTaskAdjudicator(taskId);
        locks.lockTask(taskId);
        auth.requireTaskAdjudicator(taskId);
        UUID actor = CurrentUserHolder.require().userId();
        TaskContext task = tasks.context(taskId);
        if (!formal(task)) {
            throw ApiException.unprocessable("COMPARISON_ROUND_NOT_APPLICABLE", "DEMO 使用示范准备与人工审核流程");
        }
        var sortedIds = snapshotIds == null ? null
                : snapshotIds.stream().sorted(Comparator.nullsLast(Comparator.naturalOrder())).toList();
        String hash = Hashes.sha256("freeze:" + expectedRevision + ":" + Json.write(sortedIds));
        var receiptKey = new OperationReceipts.Key(actor, "ROUND_FREEZE", taskId, operationId);
        var previousReceipt = receipts.find(receiptKey).or(() ->
                receipts.find(new OperationReceipts.Key(actor, "TASK", taskId, operationId))
                        .filter(receipt -> "COMPARISON_ROUND".equals(receipt.resultKind())));
        if (previousReceipt.isPresent()) {
            var receipt = previousReceipt.get();
            OperationReceipts.requireMatchingHash(receipt.requestHash(), hash);
            return Json.read(receipt.responseBody(), RoundView.class);
        }
        if (snapshotIds == null || snapshotIds.size() < 2 || snapshotIds.stream().anyMatch(Objects::isNull)
                || new HashSet<>(snapshotIds).size() != snapshotIds.size()) {
            throw ApiException.unprocessable("INVALID_COMPARISON_SOURCE_SET", "请选择至少两名不同作者的有效提交");
        }
        if (task.revision() != expectedRevision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "任务已更新，请重新加载比较来源", task.revision());
        }
        if (task.activeSegId() == null) {
            throw ApiException.conflict(ErrorCodes.NO_UNIFIED_SEGMENTATION, "任务尚未确认统一切割");
        }
        rounds.lockAuthorEligibility(taskId);
        Map<UUID, Candidate> eligible = rounds.candidates(task).stream().filter(c -> c.snapshotId() != null)
                .collect(Collectors.toMap(Candidate::snapshotId, Function.identity()));
        if (!eligible.keySet().containsAll(snapshotIds)) {
            throw ApiException.conflict("COMPARISON_SOURCE_CHANGED", "所选提交并非当前合格作者在该切割及指南下的最新有效版本");
        }
        var current = rounds.current(taskId);
        if (current != null && new HashSet<>(rounds.members(current.id()).stream().map(Member::snapshotId).toList())
                .equals(new HashSet<>(snapshotIds))) {
            throw ApiException.conflict("UNCHANGED_COMPARISON_SOURCES", "所选来源与当前比较轮相同");
        }
        UUID baseFinal = task.currentFinalId();
        if (baseFinal != null && !"VALID".equals(annotations.validityState("ANNOTATION_SNAPSHOT", baseFinal))) {
            baseFinal = null;
        }
        Round round = rounds.freeze(task, actor, baseFinal, snapshotIds.stream().map(eligible::get).toList());
        ArgumentPayload empty = new ArgumentPayload(ArgumentPayload.currentSchemaVersion(), List.of(), List.of(), List.of());
        adjudication.upsertDraft(taskId, task.activeSegId(), task.guideVersionId(), Json.write(empty), false, round.id());
        var newDraft = adjudication.draft(taskId).orElseThrow();
        if (!"VALID".equals(annotations.validityState("ADJUDICATION_DRAFT", newDraft.id()))) {
            annotations.recordValidity("ADJUDICATION_DRAFT", newDraft.id(), "VALID", null, round.id(), actor);
        }
        if (task.currentFinalId() != null) {
            if (baseFinal != null) {
                annotations.recordValidity("ANNOTATION_SNAPSHOT", baseFinal, "STALE", "COMPARISON_ROUND_REPLACED", round.id(), actor);
            }
            pointers.setFinalSnapshot(taskId, null);
        } else {
            rounds.advanceTaskRevision(taskId);
        }
        audit.record(actor, "COMPARISON_ROUND_FROZEN", "TASK", taskId, operationId,
                Map.of("roundId", round.id(), "revision", round.revision(), "snapshotIds", snapshotIds));
        RoundView result = view(round);
        receipts.save(receiptKey, hash, round.id(), "COMPARISON_ROUND", result);
        return result;
    }

    @Transactional
    public long withdraw(UUID taskId, UUID snapshotId, String reason, long expectedRevision, UUID operationId) {
        var initial = auth.requireTaskRead(taskId);
        if (!initial.canAdjudicate() && !initial.canWriteOwnAnnotation()) {
            throw ApiException.forbidden("只有本任务标注员或指定裁定者可以撤回或判定提交失效");
        }
        locks.lockTask(taskId);
        var access = auth.requireTaskRead(taskId);
        UUID actor = CurrentUserHolder.require().userId();
        var source = annotations.snapshotHeader(taskId, snapshotId)
                .filter(s -> "PERSONAL".equals(s.sourceKind()) && (access.canAdjudicate()
                        || access.canWriteOwnAnnotation() && actor.equals(s.ownerId())))
                .orElseThrow(() -> ApiException.notFound("提交不存在或不可访问"));
        String explanation = reason == null ? "" : reason.trim();
        var receiptKey = new OperationReceipts.Key(actor, "SNAPSHOT_REVOKE", snapshotId, operationId);
        String hash = OperationReceipts.requestHash(List.of(taskId, expectedRevision, explanation));
        var replay = receipts.replay(receiptKey, hash, Long.class);
        if (replay.isPresent()) return replay.get();
        long revision = tasks.context(taskId).revision();
        if (revision != expectedRevision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "任务已更新，请重新加载当前提交", revision);
        }
        if (CodePoints.isBlank(explanation)) {
            throw ApiException.invalid(ErrorCodes.MISSING_REASON, "撤回或判定来源失效必须说明理由");
        }
        if ("VALID".equals(annotations.validityState("ANNOTATION_SNAPSHOT", source.id()))) {
            annotations.recordValidity("ANNOTATION_SNAPSHOT", source.id(), "STALE",
                    access.canAdjudicate() && !actor.equals(source.ownerId()) ? "SOURCE_INVALIDATED" : "SOURCE_WITHDRAWN",
                    null, actor);
            audit.record(actor, "COMPARISON_SOURCE_WITHDRAWN", "ANNOTATION_SNAPSHOT", source.id(), operationId,
                    Map.of("reason", explanation, "taskId", taskId));
            // Invalidating a current final already advances the task via the database trigger.
            revision = tasks.context(taskId).revision();
            if (revision == expectedRevision) {
                rounds.advanceTaskRevision(taskId);
                revision++;
            }
        }
        receipts.save(receiptKey, hash, source.id(), "ANNOTATION_SNAPSHOT", revision);
        return revision;
    }

    RoundView view(Round round) {
        return new RoundView(round.id(), round.revision(), round.state(), round.segVersionId(),
                round.guideVersionId(), round.baseFinalSnapshotId(), rounds.members(round.id()));
    }

    static boolean formal(TaskContext task) {
        return "FORMAL".equals(task.kind());
    }
}
