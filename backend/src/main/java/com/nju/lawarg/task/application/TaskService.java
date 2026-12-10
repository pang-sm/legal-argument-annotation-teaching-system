package com.nju.lawarg.task.application;

import com.nju.lawarg.annotation.infrastructure.ReceiptRepository;
import com.nju.lawarg.common.ErrorCodes;
import com.nju.lawarg.common.Hashes;

import com.nju.lawarg.common.ApiException;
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
    private final com.nju.lawarg.common.port.ReviewProgressPort reviewProgress;
    private final com.nju.lawarg.common.AuditLog auditLog;
    private final ReceiptRepository receipts;

    public TaskService(AuthorizationPolicy auth, TaskRepository tasks, DocumentRepository documents,
                       GuideService guides, UserDirectoryPort users,
                       com.nju.lawarg.common.port.ReviewProgressPort reviewProgress,
                       com.nju.lawarg.common.AuditLog auditLog, ReceiptRepository receipts) {
        this.auth = auth;
        this.tasks = tasks;
        this.documents = documents;
        this.guides = guides;
        this.users = users;
        this.reviewProgress = reviewProgress;
        this.auditLog = auditLog;
        this.receipts = receipts;
    }

    /**
     * 创建任务。正式任务必须至少两名不同账号的独立标注员与一名指定裁定者，
     * 且裁定者不得兼任被比较的标注员；公开答案案例不得建立正式盲标任务。
     */
    @Transactional
    public AnnotationTask create(String name, UUID scopeId, UUID guideVersionId, String kind,
                                 List<UUID> annotatorIds, UUID adjudicatorId) {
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
        } else if (annotators.isEmpty()) {
            throw ApiException.unprocessable(ErrorCodes.INSUFFICIENT_ANNOTATORS, "示范任务至少需要一名准备人");
        }

        for (UUID annotator : annotators) {
            requireUserWithRole(annotator, "ANNOTATOR", "标注员");
        }
        requireUserWithRole(adjudicatorId, "ADJUDICATOR", "裁定者");

        UUID taskId = UUID.randomUUID();
        AnnotationTask task = new AnnotationTask(taskId, name.trim(), scopeId, guideVersionId, kind,
                creator.userId(), null, null, "FORMAL".equals(kind) ? null : "PREPARING", 0,
                Instant.now(), Instant.now());
        tasks.insert(task);
        tasks.insertMember(taskId, creator.userId(), "MANAGER");
        for (UUID annotator : annotators) {
            tasks.insertMember(taskId, annotator, "ANNOTATOR");
        }
        tasks.insertMember(taskId, adjudicatorId, "ADJUDICATOR");
        return task;
    }

    /** 人员调整：记录前后归属，不删除已有提交与历史来源。 */
    @Transactional
    public void changeMembers(UUID taskId, List<UUID> annotatorIds, UUID adjudicatorId,
                              Long expectedRevision, UUID operationId) {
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
        if (operationId != null) {
            var previous = receipts.find(actor, "TASK_MEMBERS", taskId, operationId);
            if (!previous.isEmpty()) {
                if (!previous.getFirst().requestHash().equals(requestHash)) {
                    throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "此操作键已用于其他人员变更");
                }
                return;
            }
        }
        if (expectedRevision != null && task.revision() != expectedRevision) {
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
        if (operationId != null) {
            receipts.insert(actor, "TASK_MEMBERS", taskId, operationId, requestHash, taskId, "TASK");
        }
    }

    /** DEMO：准备完成后提交指定审核人人工审核。 */
    @Transactional
    public void submitDemoForReview(UUID taskId) {
        CurrentUser user = CurrentUserHolder.require();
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
        tasks.bumpRevision(taskId);
    }

    /** DEMO：由指定审核人（本任务裁定者）确认发布或退回。 */
    @Transactional
    public void reviewDemo(UUID taskId, boolean approve, String note) {
        CurrentUser reviewer = CurrentUserHolder.require();
        auth.requireTaskAdjudicator(taskId);
        AnnotationTask task = tasks.lock(taskId)
                .orElseThrow(() -> ApiException.notFound("任务不存在"));
        if (!task.demo()) {
            throw ApiException.unprocessable(ErrorCodes.NOT_DEMO_TASK, "只有 DEMO 示范任务需要发布审核");
        }
        if (!"IN_REVIEW".equals(task.demoState())) {
            throw ApiException.conflict(ErrorCodes.INVALID_DEMO_STATE, "任务不在待审核状态");
        }
        if (approve && !reviewProgress.finalExists(taskId)) {
            throw ApiException.conflict(ErrorCodes.NO_FINAL_RESULT, "发布前必须存在已确认的最终示范结果");
        }
        tasks.setDemoState(taskId, approve ? "PUBLISHED" : "REJECTED");
        tasks.bumpRevision(taskId);
        auditLog.record(reviewer.userId(), approve ? "DEMO_PUBLISHED" : "DEMO_REJECTED",
                "ANNOTATION_TASK", taskId, null,
                java.util.Map.of("note", note == null ? "" : note));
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
