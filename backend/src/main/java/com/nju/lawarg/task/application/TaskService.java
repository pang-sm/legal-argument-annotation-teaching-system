package com.nju.lawarg.task.application;

import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.ErrorCodes;
import com.nju.lawarg.common.Hashes;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.CodePoints;
import com.nju.lawarg.common.port.UserDirectoryPort;
import com.nju.lawarg.guide.application.GuideService;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.application.CurrentUserHolder;
import com.nju.lawarg.task.domain.AnnotationTask;
import com.nju.lawarg.task.domain.TaskMember;
import com.nju.lawarg.task.infrastructure.DocumentRepository;
import com.nju.lawarg.task.infrastructure.TaskRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class TaskService {

    private final AuthorizationPolicy auth;
    private final TaskRepository tasks;
    private final DocumentRepository documents;
    private final GuideService guides;
    private final UserDirectoryPort users;
    private final com.nju.lawarg.common.AuditLog auditLog;
    private final OperationReceipts receipts;
    private final TaskViewService views;

    public TaskService(AuthorizationPolicy auth, TaskRepository tasks, DocumentRepository documents,
                       GuideService guides, UserDirectoryPort users,
                       com.nju.lawarg.common.AuditLog auditLog, OperationReceipts receipts, TaskViewService views) {
        this.auth = auth;
        this.tasks = tasks;
        this.documents = documents;
        this.guides = guides;
        this.users = users;
        this.auditLog = auditLog;
        this.receipts = receipts;
        this.views = views;
    }

    /**
     * 创建任务。正式任务必须至少两名不同账号的独立标注员与一名指定裁定者，
     * 且裁定者不得兼任被比较的标注员；公开答案案例不得建立正式盲标任务。
     */
    @Transactional
    public TaskView create(String name, UUID scopeId, UUID guideVersionId, String kind,
                           List<UUID> annotatorIds, UUID adjudicatorId, UUID operationId) {
        CurrentUser creator = CurrentUserHolder.require();
        if (!creator.roles().contains("CREATOR")) {
            throw ApiException.forbidden("需要任务创建者角色");
        }
        if (name == null || name.isBlank()) {
            throw ApiException.invalid(ErrorCodes.INVALID_TASK_NAME, "任务名称不能为空");
        }
        if (!"FORMAL".equals(kind) && !"DEMO".equals(kind)) {
            throw ApiException.invalid(ErrorCodes.INVALID_TASK_KIND, "任务性质只能为 FORMAL 或 DEMO");
        }
        DocumentRepository.ScopeContext scope = documents.scopeContext(scopeId)
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.INVALID_SCOPE, "理由范围不存在"));
        if (!scope.document().createdBy().equals(creator.userId())) {
            throw ApiException.notFound("理由范围不存在");
        }
        var key = new OperationReceipts.Key(creator.userId(), "TASK_CREATE",
                OperationReceipts.CREATION_SCOPE, operationId);
        var request = new TaskCreation(name.trim(), scopeId, guideVersionId, kind,
                annotatorIds == null ? List.of() : annotatorIds.stream()
                        .distinct().sorted(java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())).toList(),
                adjudicatorId);
        String requestHash = OperationReceipts.requestHash(request);
        receipts.lock(key);
        var replay = receipts.replay(key, requestHash, TaskView.class);
        if (replay.isPresent()) return replay.get();

        // 确认指南版本真实存在；不存在时拒绝，不回退为“当前最新”
        if ("FORMAL".equals(kind)) {
            guides.requireActiveRuleSet(guideVersionId);
        } else {
            guides.ruleSet(guideVersionId);
        }

        Set<UUID> annotators = new LinkedHashSet<>(annotatorIds == null ? List.of() : annotatorIds);
        if (annotators.contains(null)) {
            throw ApiException.invalid(ErrorCodes.INVALID_MEMBER, "标注员账号不能为空");
        }
        if (adjudicatorId == null) {
            throw ApiException.invalid(ErrorCodes.MISSING_ADJUDICATOR, "必须指定一名裁定者");
        }
        if ("FORMAL".equals(kind)) {
            if (scope.document().answerPublic()) {
                throw ApiException.unprocessable(ErrorCodes.ANSWER_PUBLIC_FORMAL,
                        "该案例已公开完整标准答案，不能建立正式盲标任务，请使用 DEMO 示范任务");
            }
            if (annotators.size() < 2) {
                throw ApiException.unprocessable(ErrorCodes.INSUFFICIENT_ANNOTATORS,
                        "正式任务至少需要两名不同账号的独立标注员");
            }
            if (annotators.contains(adjudicatorId)) {
                throw ApiException.unprocessable(ErrorCodes.ROLE_CONFLICT,
                        "正式任务中裁定者不得兼任被比较的独立标注员");
            }
        } else {
            requireDemoPreparer(annotators);
        }

        for (UUID annotator : annotators) {
            requireUserWithRole(annotator, "ANNOTATOR", "标注员");
        }
        requireUserWithRole(adjudicatorId, "ADJUDICATOR", "裁定者");

        UUID taskId = UUID.randomUUID();
        AnnotationTask task = new AnnotationTask(taskId, name.trim(), scopeId, guideVersionId, kind,
                creator.userId(), null, null, null, null, null, "FORMAL".equals(kind) ? null : "PREPARING", 0,
                Instant.now(), Instant.now());
        tasks.insert(task);
        tasks.insertMember(taskId, creator.userId(), "MANAGER");
        for (UUID annotator : annotators) {
            tasks.insertMember(taskId, annotator, "ANNOTATOR");
        }
        tasks.insertMember(taskId, adjudicatorId, "ADJUDICATOR");
        TaskView response = views.view(taskId);
        receipts.save(key, requestHash, taskId, "TASK", response);
        return response;
    }

    private static void requireDemoPreparer(Set<UUID> annotators) {
        if (annotators.isEmpty()) {
            throw ApiException.unprocessable(ErrorCodes.INSUFFICIENT_ANNOTATORS, "示范任务至少需要一名准备人");
        }
    }

    private record TaskCreation(String name, UUID scopeId, UUID guideVersionId, String kind,
                                List<UUID> annotators, UUID adjudicatorId) {}

    /** 人员调整：记录前后归属，不删除已有提交与历史来源。 */
    @Transactional
    public TaskView changeMembers(UUID taskId, List<UUID> annotatorIds, UUID adjudicatorId,
                                  long expectedRevision, UUID operationId) {
        auth.requireTaskManager(taskId);
        AnnotationTask task = tasks.lock(taskId)
                .orElseThrow(() -> ApiException.notFound("任务不存在"));
        auth.requireTaskManager(taskId);
        UUID actor = CurrentUserHolder.require().userId();
        Set<UUID> wanted = new LinkedHashSet<>(annotatorIds == null ? List.of() : annotatorIds);
        if (wanted.contains(null)) {
            throw ApiException.invalid(ErrorCodes.INVALID_MEMBER, "标注员账号不能为空");
        }
        String requestHash = Hashes.sha256(expectedRevision + "|" + adjudicatorId + "|" + wanted.stream().sorted().toList());
        var key = new OperationReceipts.Key(actor, "TASK_MEMBERS", taskId, operationId);
        var previous = receipts.find(key);
        if (previous.isPresent()) {
            var receipt = previous.get();
            OperationReceipts.requireMatchingHash(receipt.requestHash(), requestHash);
            return receipt.responseBody() == null ? null
                    : com.nju.lawarg.common.Json.read(receipt.responseBody(), TaskView.class);
        }
        if (task.revision() != expectedRevision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "任务成员已更新，请刷新核对", task.revision());
        }
        for (UUID id : wanted) {
            requireUserWithRole(id, "ANNOTATOR", "标注员");
        }
        if (adjudicatorId != null) {
            requireUserWithRole(adjudicatorId, "ADJUDICATOR", "裁定者");
        }
        if ("FORMAL".equals(task.kind())) {
            if (wanted.size() < 2) {
                throw ApiException.unprocessable(ErrorCodes.INSUFFICIENT_ANNOTATORS,
                        "正式任务至少需要两名不同账号的独立标注员");
            }
            UUID finalAdjudicator = adjudicatorId != null
                    ? adjudicatorId
                    : tasks.adjudicatorId(taskId).orElse(null);
            if (finalAdjudicator == null) {
                throw ApiException.unprocessable(ErrorCodes.MISSING_ADJUDICATOR, "正式任务必须保留一名指定裁定者");
            }
            if (wanted.contains(finalAdjudicator)) {
                throw ApiException.unprocessable(ErrorCodes.ROLE_CONFLICT,
                        "正式任务中裁定者不得兼任被比较的独立标注员");
            }
        } else {
            requireDemoPreparer(wanted);
        }

        Set<UUID> current = new LinkedHashSet<>(tasks.annotatorIds(taskId));
        UUID currentAdjudicator = tasks.adjudicatorId(taskId).orElse(null);
        boolean replaceAdjudicator = adjudicatorId != null && !Objects.equals(currentAdjudicator, adjudicatorId);
        for (UUID id : current) {
            if (!wanted.contains(id)) tasks.endMember(taskId, id, "ANNOTATOR");
        }
        if (replaceAdjudicator && currentAdjudicator != null) {
            tasks.endMember(taskId, currentAdjudicator, "ADJUDICATOR");
        }
        for (UUID id : wanted) {
            if (!current.contains(id)) tasks.insertMember(taskId, id, "ANNOTATOR");
        }
        if (replaceAdjudicator) tasks.insertMember(taskId, adjudicatorId, "ADJUDICATOR");
        tasks.bumpRevision(taskId);
        var response = views.view(taskId);
        receipts.save(key, requestHash, taskId, "TASK", response);
        return response;
    }

    /** DEMO：准备完成后提交指定审核人人工审核。 */
    @Transactional
    public void submitDemoForReview(UUID taskId) {
        auth.requireTaskManager(taskId);
        AnnotationTask task = tasks.lock(taskId)
                .orElseThrow(() -> ApiException.notFound("任务不存在"));
        if (!task.demo()) {
            throw ApiException.unprocessable(ErrorCodes.NOT_DEMO_TASK, "只有 DEMO 示范任务需要发布审核");
        }
        if (!("PREPARING".equals(task.demoState()) || "REJECTED".equals(task.demoState()))) {
            throw ApiException.conflict(ErrorCodes.INVALID_DEMO_STATE, "当前状态不能提交审核");
        }
        tasks.setDemoState(taskId, "IN_REVIEW");
    }

    public record DemoPublication(UUID snapshotId, UUID publishedDemoId, String demoState) {}

    @Transactional
    public DemoPublication publishDemo(UUID taskId, UUID segVersionId, boolean graphConfirmed,
                                       String note, long preparedRevision, UUID operationId) {
        AnnotationTask task = lockDemoForReview(taskId);
        UUID reviewer = CurrentUserHolder.require().userId();
        var key = new OperationReceipts.Key(reviewer, "DEMO_PUBLISH", taskId, operationId);
        record PublicationRequest(UUID segmentation, boolean graphConfirmed, String note, long preparedRevision) {}
        String requestHash = OperationReceipts.requestHash(new PublicationRequest(segVersionId, graphConfirmed,
                note == null ? null : note.trim(), preparedRevision));
        var replay = receipts.replay(key, requestHash, DemoPublication.class);
        if (replay.isPresent()) return replay.get();
        requireReviewState(task);
        if (segVersionId == null || !segVersionId.equals(task.activeSegId())) {
            throw ApiException.conflict(ErrorCodes.STALE_SEGMENTATION, "审核依据的标准切割已更新");
        }
        requirePreparedDemo(task);
        if (preparedRevision != task.demoPreparedRevision()) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "待审核示范已更新", task.demoPreparedRevision());
        }
        if (!graphConfirmed) {
            throw ApiException.unprocessable(ErrorCodes.GRAPH_NOT_CONFIRMED, "发布前须审核并确认示范图示");
        }
        DemoPublication result = publishPreparedDemo(task, reviewer, note, operationId);
        receipts.save(key, requestHash, result.snapshotId(), "ANNOTATION_SNAPSHOT", result);
        return result;
    }

    /** 审核退回一直保留原版本。旧客户端的确认由相同发布约束校验。 */
    @Transactional
    public void reviewDemo(UUID taskId, boolean approve, String note) {
        AnnotationTask task = lockDemoForReview(taskId);
        requireReviewState(task);
        UUID reviewer = CurrentUserHolder.require().userId();
        if (approve) {
            requirePreparedDemo(task);
            throw new ApiException(org.springframework.http.HttpStatus.PRECONDITION_REQUIRED,
                    ErrorCodes.MISSING_IF_MATCH, "请使用示范发布接口提交待审核版本");
        }
        if (CodePoints.isBlank(note)) {
            throw ApiException.unprocessable(ErrorCodes.MISSING_REASON, "请输入退回审核理由");
        }
        tasks.setDemoState(taskId, "REJECTED");
        auditLog.record(reviewer, "DEMO_REJECTED", "ANNOTATION_TASK", taskId, null,
                java.util.Map.of("note", note.trim()));
    }

    private AnnotationTask lockDemoForReview(UUID taskId) {
        auth.requireTaskAdjudicator(taskId);
        AnnotationTask task = tasks.lock(taskId)
                .orElseThrow(() -> ApiException.notFound("任务不存在"));
        auth.requireTaskAdjudicator(taskId);
        if (!task.demo()) {
            throw ApiException.conflict(ErrorCodes.NOT_DEMO_TASK, "只有 DEMO 示范任务需要发布审核");
        }
        return task;
    }

    private static void requireReviewState(AnnotationTask task) {
        if (!"IN_REVIEW".equals(task.demoState())) {
            throw ApiException.conflict(ErrorCodes.INVALID_DEMO_STATE, "任务不在待审核状态");
        }
    }

    private void requirePreparedDemo(AnnotationTask task) {
        if (task.demoPreparedId() == null || !tasks.validDemoPreparation(task.demoPreparedId())) {
            throw ApiException.conflict(ErrorCodes.NO_FINAL_RESULT, "发布前必须存在已确认的最终示范结果");
        }
    }

    private DemoPublication publishPreparedDemo(AnnotationTask task, UUID reviewer, String note, UUID operationId) {
        if (CodePoints.isBlank(note)) {
            throw ApiException.unprocessable(ErrorCodes.MISSING_REASON, "请输入示范审核说明");
        }
        tasks.publishDemo(task, reviewer, note.trim());
        auditLog.record(reviewer, "DEMO_PUBLISHED", "ANNOTATION_TASK", task.id(), operationId,
                java.util.Map.of("note", note.trim(), "snapshotId", task.demoPreparedId().toString()));
        return new DemoPublication(task.demoPreparedId(), task.demoPreparedId(), "PUBLISHED");
    }

    private void requireUserWithRole(UUID userId, String role, String label) {
        UserDirectoryPort.UserSummary user = users.find(userId)
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.UNKNOWN_USER, "账号不存在: " + userId));
        if (!user.active()) {
            throw ApiException.unprocessable(ErrorCodes.INACTIVE_USER, "账号已停用: " + user.displayName());
        }
        if (!user.roles().contains(role)) {
            throw ApiException.unprocessable(ErrorCodes.MISSING_ROLE,
                    user.displayName() + " 不具备" + label + "角色");
        }
    }

    public List<TaskMember> members(UUID taskId) {
        return tasks.members(taskId);
    }

    public List<String> annotatorNames(UUID taskId) {
        List<String> names = new ArrayList<>();
        for (UUID id : tasks.annotatorIds(taskId)) {
            users.find(id).ifPresent(u -> names.add(u.displayName()));
        }
        return names;
    }
}
