package com.nju.lawarg.task.application;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.identity.domain.RoleCode;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.nju.lawarg.common.port.AnnotationProgressPort;
import com.nju.lawarg.common.port.ReviewProgressPort;
import com.nju.lawarg.common.port.TaskAccess;
import com.nju.lawarg.common.port.UserDirectoryPort;
import com.nju.lawarg.guide.application.GuideService;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUserHolder;
import com.nju.lawarg.task.domain.AnnotationTask;
import com.nju.lawarg.task.domain.TaskMember;
import com.nju.lawarg.task.infrastructure.DocumentRepository;
import com.nju.lawarg.task.infrastructure.TaskRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class TaskViewService {

    private final AuthorizationPolicy auth;
    private final TaskRepository tasks;
    private final TaskContextService contextService;
    private final DocumentRepository documents;
    private final GuideService guides;
    private final UserDirectoryPort users;
    private final AnnotationProgressPort annotationProgress;
    private final ReviewProgressPort reviewProgress;

    public TaskViewService(AuthorizationPolicy auth, TaskRepository tasks, TaskContextService contextService,
                           DocumentRepository documents, GuideService guides, UserDirectoryPort users,
                           AnnotationProgressPort annotationProgress, ReviewProgressPort reviewProgress) {
        this.auth = auth;
        this.tasks = tasks;
        this.contextService = contextService;
        this.documents = documents;
        this.guides = guides;
        this.users = users;
        this.annotationProgress = annotationProgress;
        this.reviewProgress = reviewProgress;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TaskView view(UUID taskId) {
        if (!auth.currentTaskAccess(taskId).canReadTask()) {
            throw ApiException.notFound("任务不存在或不可访问");
        }
        return build(taskId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<TaskView> listMine(String kind, String stage, String keyword, boolean pending, PageRequest page) {
        if (kind != null && !List.of("FORMAL", "DEMO").contains(kind)) {
            throw ApiException.unprocessable("INVALID_TASK_KIND", "不支持该任务性质");
        }
        if (stage != null && !List.of("SEGMENTATION", "ANNOTATION", "ADJUDICATION", "COMPLETED").contains(stage)) {
            throw ApiException.unprocessable("INVALID_TASK_STAGE", "不支持该任务阶段");
        }
        var user = CurrentUserHolder.require();
        var available = tasks.pageVisible(user.userId(), user.has(RoleCode.CREATOR), user.has(RoleCode.ANNOTATOR),
                user.has(RoleCode.ADJUDICATOR), user.has(RoleCode.TEACHER), kind, stage, keyword.strip(), pending, page);
        return PageView.of(page, available.items().stream().map(id -> {
            boolean sample = !auth.currentTaskAccess(id).canReadTask();
            return build(id, sample);
        }).toList(), available.total());
    }

    /** 已发布的 DEMO 示范对所有登录用户可见；不要求任务成员资格。 */
    public List<TaskView> publishedDemoSamples() {
        auth.requireAuthenticated();
        return tasks.publishedDemos().stream().map(t -> build(t.id(), true)).toList();
    }

    public List<TaskView> listAllReadable() {
        var user = CurrentUserHolder.require();
        List<TaskView> views = new ArrayList<>();
        for (AnnotationTask task : tasks.tasksVisibleTo(user.userId())) {
            if (auth.currentTaskAccess(task.id()).canReadTask()) {
                views.add(build(task.id()));
            }
        }
        return views;
    }

    private TaskView build(UUID taskId) {
        return build(taskId, false);
    }

    private TaskView build(UUID taskId, boolean publicSample) {
        AnnotationTask task = tasks.find(taskId)
                .orElseThrow(() -> ApiException.notFound("任务不存在"));
        DocumentRepository.ScopeContext scope = documents.scopeContext(task.scopeId())
                .orElseThrow(() -> ApiException.notFound("理由范围不存在"));
        String guideCode;
        try {
            guideCode = guides.ruleSet(task.guideVersionId()).versionCode();
        } catch (ApiException e) {
            guideCode = "未知版本";
        }

        TaskAccess access = publicSample
                ? new TaskAccess(taskId, true, false, false, false, false, false)
                : auth.requireTaskRead(taskId);
        List<TaskMember> members = publicSample ? List.of() : tasks.members(taskId);
        Map<UUID, UserDirectoryPort.UserSummary> userMap = (members.isEmpty()
                ? java.util.stream.Stream.<UserDirectoryPort.UserSummary>empty() : users.findAll().stream())
                .collect(Collectors.toMap(UserDirectoryPort.UserSummary::id, Function.identity()));

        List<TaskView.MemberView> memberViews = members.stream()
                .map(m -> {
                    var u = userMap.get(m.userId());
                    return new TaskView.MemberView(m.userId(),
                            u == null ? "未知账号" : u.displayName(),
                            u == null ? "" : u.loginName(),
                            m.memberKind(), m.endedAt() == null, m.assignedAt());
                })
                .sorted(Comparator.comparing(TaskView.MemberView::memberKind))
                .toList();

        AnnotationProgressPort.TaskProgress progress = publicSample ? null : annotationProgress.progress(taskId);
        Boolean myDraftSubmitted = null;
        String myProposalState = null;
        if (access.canWriteOwnAnnotation()) {
            UUID me = CurrentUserHolder.require().userId();
            myDraftSubmitted = progress.submissions().stream()
                    .anyMatch(s -> me.equals(s.userId()) && "SUBMITTED".equals(s.state()));
            myProposalState = annotationProgress.myProposalState(taskId);
        }
        String comparisonRoundState = publicSample || task.demo() ? null : reviewProgress.comparisonRoundState(taskId);
        int pendingReviews = publicSample ? 0 : reviewProgress.pendingReviewCount(taskId);
        boolean finalExists = task.demo() ? task.publishedDemoId() != null || (!publicSample && task.demoPreparedId() != null)
                : reviewProgress.finalExists(taskId) || task.currentFinalId() != null;

        String myRole = access.creator() || access.manager() ? "MANAGER"
                : access.adjudicator() ? "ADJUDICATOR"
                : access.annotator() ? "ANNOTATOR" : "VIEWER";

        return new TaskView(task.id(), task.name(), task.kind(), task.demoState(),
                scope.document().documentType(), scope.document().title(), scope.document().answerPublic(),
                task.guideVersionId(), guideCode, task.scopeId(), scope.scope().startCp(), scope.scope().endCp(),
                scope.scope().endCp() - scope.scope().startCp(), myRole, task.revision(),
                task.activeSegId(), task.currentFinalId(), task.publishedDemoId(),
                publicSample ? null : task.demoPreparedId(), publicSample ? null : task.demoPreparedRevision(),
                task.activeSegId() != null, finalExists,
                publicSample ? 0 : progress.annotatorMembers(), publicSample ? 0 : progress.submittedCount(), pendingReviews,
                access.canWriteOwnAnnotation(), access.canAdjudicate(), comparisonRoundState,
                myDraftSubmitted, myProposalState, memberViews, task.createdAt());
    }
}
