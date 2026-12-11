package com.nju.lawarg.teaching.application;

import com.nju.lawarg.common.ErrorCodes;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.argument.application.RelationValidator;
import com.nju.lawarg.argument.application.ValidationResult;
import com.nju.lawarg.annotation.infrastructure.ReceiptRepository;
import com.nju.lawarg.annotation.application.PublishedDemoReader;
import com.nju.lawarg.argument.application.ExpressionFormatter;
import com.nju.lawarg.argument.domain.ArgumentPayload;
import com.nju.lawarg.argument.graph.GraphProjector;
import com.nju.lawarg.argument.graph.GraphView;
import com.nju.lawarg.common.port.SnapshotReadPort;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.common.Json;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.IfMatch;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.common.port.ScopeReadPort;
import com.nju.lawarg.common.port.RoleQueryPort;
import com.nju.lawarg.common.port.UserDirectoryPort;
import com.nju.lawarg.guide.application.GuideService;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.application.CurrentUserHolder;
import com.nju.lawarg.teaching.domain.TeachingAttemptPayload;
import com.nju.lawarg.teaching.infrastructure.TeachingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class TeachingService {

    public record PlanSegment(String key, int startCp, int endCp, String quote, UUID segmentId) {
    }

    public record PlanInput(String key, int startCp, int endCp) {
    }

    public record MemberView(String userId, String displayName, String eligibility, boolean active) {
    }

    public record ActivityView(String id, String name, String teacherId, String teacherName,
                               String scopeId, String documentTitle, String documentType,
                               String guideVersionId, String state, long revision,
                               String answerKeyId, Integer answerVersion, boolean answerPublished,
                               List<MemberView> members, List<PlanSegment> segments,
                               int memberCount, int submittedCount, String myRole,
                               UUID demoTaskId, UUID demoFinalSnapshotId, UUID standardSegVersionId) {
    }

    public record ItemView(String id, String itemKey, String dimension, String expectedValue,
                           String guideSection, boolean enabled, String answerStatus, String unanswerableReason) {
    }

    public record DemoExample(UUID snapshotId, UUID guideVersionId, List<PlanSegment> segments,
                              List<SnapshotReadPort.ElementItem> elements, List<String> expressions,
                              GraphView graph) {}

    public record AnswerKeyView(String id, String activityId, int versionNo, String state,
                                List<ItemView> items, UUID segVersionId, UUID guideVersionId, Long activityRevision) {
        AnswerKeyView withActivityRevision(long revision) {
            return new AnswerKeyView(id, activityId, versionNo, state, items, segVersionId, guideVersionId, revision);
        }
    }

    public record AttemptView(String activityId, String revision, String state, boolean submitted,
                              List<PlanSegment> segments, String reasonText,
                              List<TeachingAttemptPayload.ElementAnswer> elements,
                              List<TeachingAttemptPayload.RelationAnswer> relationNodes,
                              List<String> roots, UUID snapshotId, UUID answerKeyId, Integer answerVersion,
                              Integer correct, Integer comparable, Score historicalScore, UUID standardSegVersionId,
                              int attemptNo, List<TeachingRepository.SubmissionHistory> history) {
    }

    public record FeedbackView(UUID feedbackId, String itemKey, String dimension, String expected, String actual,
                               Boolean correct, String difference, String guideRef, UUID answerKeyId,
                               Integer answerVersion, String answerStatus) {
    }

    public record Score(int correct, int comparable) {
    }

    public record SummaryRow(String learnerId, String displayName, String state, Integer correct,
                             Integer comparable, UUID answerKeyId, Integer answerVersion,
                             List<FeedbackView> differences, Integer configured, Integer answerable,
                             Integer answered, Score historicalScore) {
    }

    public record SummaryView(String activityId, String activityName, int memberCount,
                              int submittedCount, int historicalSubmittedCount, List<SummaryRow> rows,
                              List<SummaryRow> formerRows, String note) {
    }

    private record RecordedFeedback(List<FeedbackView> items, Integer correct, Integer comparable,
                                    Integer configured, Integer answerable, Integer answered, Score historicalScore) {
    }

    private record AnswerContext(Set<String> segments, GuideRuleSet guide) {
        String reason(String itemKey, String dimension, JsonNode expected) {
            return AnswerComparator.unanswerableReason(itemKey, dimension, expected, segments, guide);
        }
    }

    private final AuthorizationPolicy auth;
    private final UserDirectoryPort users;
    private final RoleQueryPort roles;
    private final ScopeReadPort scopes;
    private final GuideService guides;
    private final TeachingRepository repository;
    private final RelationValidator validator;
    private final AnswerComparator comparator;
    private final ReceiptRepository receipts;
    private final PublishedDemoReader demos;
    private final GraphProjector graphs;
    private final ExpressionFormatter expressions;

    public TeachingService(AuthorizationPolicy auth, UserDirectoryPort users, RoleQueryPort roles,
                           ScopeReadPort scopes, GuideService guides, TeachingRepository repository,
                           RelationValidator validator, AnswerComparator comparator, ReceiptRepository receipts,
                           PublishedDemoReader demos, GraphProjector graphs, ExpressionFormatter expressions) {
        this.auth = auth;
        this.users = users;
        this.roles = roles;
        this.scopes = scopes;
        this.guides = guides;
        this.repository = repository;
        this.validator = validator;
        this.comparator = comparator;
        this.receipts = receipts;
        this.demos = demos;
        this.graphs = graphs;
        this.expressions = expressions;
    }

    // ------------------------------------------------------------ 活动

    @Transactional
    public ActivityView create(String name, UUID scopeId, UUID guideVersionId, List<PlanInput> plan,
                               List<UUID> memberIds, UUID demoTaskId, UUID demoFinalSnapshotId,
                               UUID requestedSegVersionId, String operationKey) {
        CurrentUser teacher = auth.requireRole(com.nju.lawarg.identity.domain.RoleCode.TEACHER);
        if (name == null || name.isBlank()) {
            throw ApiException.invalid(ErrorCodes.INVALID_ACTIVITY_NAME, "活动名称不能为空");
        }
        if (demoFinalSnapshotId == null) {
            if (scopeId != null) {
                scopes.teachingSource(scopeId, teacher.userId());
            }
            throw ApiException.unprocessable("MISSING_ACTIVITY_SOURCE", "新教学活动须绑定已发布的 DEMO 成果");
        }
        UUID operationId = OperationReceipts.requireOperation(operationKey);
        record CreateActivity(String name, UUID scope, UUID guide, List<PlanInput> plan, List<UUID> members,
                              UUID demoTask, UUID demoSnapshot, UUID segmentation) { }
        String requestHash = Hashes.sha256(Json.write(new CreateActivity(name.trim(), scopeId, guideVersionId, plan,
                memberIds, demoTaskId, demoFinalSnapshotId, requestedSegVersionId)));
        receipts.lock(teacher.userId(), "ACTIVITY_CREATE", teacher.userId(), operationId);
        var existing = receipts.find(teacher.userId(), "ACTIVITY_CREATE", teacher.userId(), operationId);
        if (!existing.isEmpty()) {
            var receipt = existing.getFirst();
            if (!receipt.requestHash().equals(requestHash)) {
                throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "此操作键已用于其他教学活动");
            }
            return Json.read(receipt.responseBody(), ActivityView.class);
        }

        var sample = demos.lockCurrent(demoFinalSnapshotId).orElseThrow(() ->
                ApiException.conflict("DEMO_SOURCE_CHANGED", "示范已更新或尚未发布，请重新选择教学素材"));
        if ((demoTaskId != null && !demoTaskId.equals(sample.taskId()))
                || (requestedSegVersionId != null && !requestedSegVersionId.equals(sample.segVersionId()))
                || (scopeId != null && !scopeId.equals(sample.scopeId()))
                || (guideVersionId != null && !guideVersionId.equals(sample.guideVersionId()))) {
            throw ApiException.conflict("DEMO_SOURCE_CHANGED", "示范版本已更新，请重新选择教学素材");
        }
        var segments = sample.segments().stream()
                .map(segment -> new PlanSegment("S" + segment.ordinal(), segment.startCp(), segment.endCp(),
                        segment.quote(), segment.id())).toList();
        var expectedPlan = segments.stream().map(segment ->
                new PlanInput(segment.key(), segment.startCp(), segment.endCp())).toList();
        if (segments.isEmpty() || (plan != null && !expectedPlan.equals(plan))) {
            throw ApiException.conflict("DEMO_SEGMENT_PLAN_CHANGED", "教学片段须与所选示范的标准切割完全一致");
        }

        UUID activityId = UUID.randomUUID();
        TeachingRepository.ActivityRow row = new TeachingRepository.ActivityRow(activityId, name.trim(),
                teacher.userId(), sample.scopeId(), sample.guideVersionId(), null, "OPEN", 0,
                Json.write(segments), Instant.now(), sample.taskId(), demoFinalSnapshotId, sample.segVersionId());
        repository.insertActivity(row);
        if (memberIds != null) {
            for (UUID memberId : new java.util.LinkedHashSet<>(memberIds)) {
                addMemberInternal(activityId, memberId);
            }
        }
        ActivityView created = view(activityId);
        receipts.insert(teacher.userId(), "ACTIVITY_CREATE", teacher.userId(), operationId, requestHash,
                activityId, "ACTIVITY", Json.write(created));
        return created;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<ActivityView> list(PageRequest page) {
        CurrentUser user = auth.requireAuthenticated();
        Map<UUID, TeachingRepository.ActivityRow> activities = new LinkedHashMap<>();
        if (user.roles().contains("TEACHER")) {
            repository.activitiesByTeacher(user.userId()).forEach(a -> activities.put(a.id(), a));
        }
        repository.activitiesForLearner(user.userId()).forEach(a -> {
            if (hasLearningEligibility(a.id(), user)) activities.putIfAbsent(a.id(), a);
        });
        var items = activities.values().stream()
                .sorted(java.util.Comparator.comparing(TeachingRepository.ActivityRow::createdAt).reversed()
                        .thenComparing(TeachingRepository.ActivityRow::id))
                .skip(page.offset()).limit(page.pageSize()).map(a -> view(a.id())).toList();
        return PageView.of(page, items, activities.size());
    }

    @Transactional(readOnly = true)
    public DemoExample demoExample(UUID activityId) {
        var activity = view(activityId);
        if (activity.demoFinalSnapshotId() == null) {
            throw ApiException.notFound("活动未留存已审核的示范版本");
        }
        var snapshot = demos.historical(activity.demoTaskId(), activity.demoFinalSnapshotId())
                .orElseThrow(() -> ApiException.notFound("活动未留存已审核的示范版本"));
        var elements = snapshot.elements().stream().map(e ->
                new ArgumentPayload.ElementInput(e.segmentId(), e.labelCode(), e.propositionText())).toList();
        var nodes = snapshot.relationNodes().stream().map(node -> new ArgumentPayload.RelationNodeInput(
                node.nodeId(), node.kind(), node.args().stream().map(arg -> new ArgumentPayload.ArgInput(
                arg.relationRef() ? null : arg.segmentOrRelationId(),
                arg.relationRef() ? arg.segmentOrRelationId() : null)).toList())).toList();
        var labels = elements.stream().collect(Collectors.toMap(ArgumentPayload.ElementInput::segmentId,
                ArgumentPayload.ElementInput::labelCode));
        var payload = new ArgumentPayload(ArgumentPayload.currentSchemaVersion(), elements, nodes, snapshot.roots());
        var relations = validator.validate(payload, guides.ruleSet(snapshot.guideVersionId()), labels, true, false).normalized();
        Map<String, Integer> ordinals = new LinkedHashMap<>();
        for (int i = 0; i < activity.segments().size(); i++) {
            ordinals.put(activity.segments().get(i).segmentId().toString(), i + 1);
        }
        java.util.function.Function<String, String> labeler = id -> "P" + ordinals.get(id);
        return new DemoExample(snapshot.snapshotId(), snapshot.guideVersionId(), activity.segments(), snapshot.elements(),
                expressions.formatRoots(relations, labeler, ordinals::get), graphs.project(relations, labeler, ordinals::get));
    }

    public ActivityView view(UUID activityId) {
        CurrentUser user = auth.requireAuthenticated();
        TeachingRepository.ActivityRow activity = repository.findActivity(activityId)
                .orElseThrow(() -> ApiException.notFound("教学活动不存在"));
        boolean isTeacher = activity.teacherId().equals(user.userId()) && user.roles().contains("TEACHER");
        boolean isMember = hasLearningEligibility(activityId, user);
        if (!isTeacher && !isMember) {
            throw ApiException.notFound("教学活动不存在");
        }
        List<MemberView> members = new ArrayList<>();
        var roster = repository.members(activityId);
        var names = users.displayNames(roster.stream().map(TeachingRepository.MemberRow::learnerId).collect(Collectors.toSet()));
        if (isTeacher) {
            for (var m : roster) {
                String name = names.getOrDefault(m.learnerId(), "未知账号");
                members.add(new MemberView(m.learnerId().toString(), name, m.eligibility(),
                        m.endedAt() == null));
            }
        }
        List<PlanSegment> segments = Json.readList(activity.segmentPlan(), PlanSegment.class);
        String guideVersionId = activity.guideVersionId().toString();
        Integer answerVersion = null;
        boolean answerPublished = false;
        if (activity.answerKeyId() != null) {
            var key = repository.findAnswerKey(activity.answerKeyId()).orElse(null);
            if (key != null) {
                answerVersion = key.versionNo();
                answerPublished = "PUBLISHED".equals(key.state());
            }
        }
        int memberCount = isTeacher ? (int) members.stream().filter(MemberView::active).count() : 0;
        int submitted = repository.countAttempts(activityId, "SUBMITTED");
        String myRole = isTeacher ? "TEACHER" : "LEARNER";
        return new ActivityView(activityId.toString(), activity.name(), activity.teacherId().toString(),
                users.find(activity.teacherId()).map(UserDirectoryPort.UserSummary::displayName)
                        .orElse("未知"), activity.scopeId().toString(), scopes.scope(activity.scopeId()).documentTitle(),
                scopes.scope(activity.scopeId()).documentType(), guideVersionId, activity.state(),
                activity.revision(), isTeacher && activity.answerKeyId() != null ? activity.answerKeyId().toString() : null,
                isTeacher ? answerVersion : null, isTeacher && answerPublished, members, segments,
                memberCount, isTeacher ? submitted : 0, myRole,
                activity.demoTaskId(), activity.demoFinalSnapshotId(), activity.standardSegVersionId());
    }

    @Transactional
    public ActivityView changeMembers(UUID activityId, List<UUID> add, List<UUID> remove, String ifMatch, String key) {
        var activity = requireTeacherOwns(activityId);
        ActivityWrite write = activityWrite(activity, ifMatch, key, "ACTIVITY_MEMBERS",
                Json.write(List.of(safe(add), safe(remove))));
        var replay = replayWrite(activityId, write, ActivityView.class);
        if (replay != null) return replay;
        validateActivityWrite(activity, write);
        if (add != null) {
            for (UUID memberId : new java.util.LinkedHashSet<>(add)) {
                addMemberInternal(activityId, memberId);
            }
        }
        if (remove != null) {
            for (UUID memberId : remove) {
                repository.endMember(activityId, memberId);
            }
        }
        repository.bumpActivityRevision(activityId);
        var result = view(activityId);
        saveWrite(activityId, write, activityId, "ACTIVITY", result);
        return result;
    }

    @Transactional
    public ActivityView close(UUID activityId, long revision, UUID operationId) {
        var activity = requireTeacherOwns(activityId);
        UUID teacher = CurrentUserHolder.require().userId();
        String requestHash = Hashes.sha256("close:" + revision);
        var existing = receipts.find(teacher, "ACTIVITY_CLOSE", activityId, operationId);
        if (!existing.isEmpty()) {
            var receipt = existing.getFirst();
            requireMatchingReceipt(requestHash, receipt);
            return Json.read(receipt.responseBody(), ActivityView.class);
        }
        requireOpenActivity(activity);
        if (activity.revision() != revision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "教学活动已更新", activity.revision());
        }
        repository.setState(activityId, "CLOSED");
        var closed = view(activityId);
        receipts.insert(teacher, "ACTIVITY_CLOSE", activityId, operationId, requestHash, activityId,
                "ACTIVITY", Json.write(closed));
        return closed;
    }

    private void addMemberInternal(UUID activityId, UUID userId) {
        UserDirectoryPort.UserSummary user = users.find(userId)
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.UNKNOWN_USER, "账号不存在"));
        if (!user.active()) {
            throw ApiException.unprocessable(ErrorCodes.INACTIVE_USER, "账号已停用");
        }
        String eligibility;
        if (user.roles().contains("STUDENT")) {
            eligibility = "STUDENT";
        } else if (user.roles().contains("ANNOTATOR")) {
            // 标注员参加试标需要显式的培训资格，由教师添加即为授予
            eligibility = "TRAINED_ANNOTATOR";
        } else {
            throw ApiException.unprocessable(ErrorCodes.INELIGIBLE_LEARNER,
                    user.displayName() + " 不具备学生身份或培训资格");
        }
        if (repository.activeMember(activityId, userId).isPresent()) {
            return;
        }
        repository.addMember(activityId, userId, eligibility);
    }

    // ------------------------------------------------------------ 答案

    public record AnswerItemInput(String itemKey, String dimension, JsonNode expectedValue,
                                  String guideSection, Boolean enabled, UUID segmentId) {
    }

    @Transactional
    public AnswerKeyView createAnswerKey(UUID activityId, List<AnswerItemInput> items, boolean publish,
                                         String ifMatch, String operationKey) {
        CurrentUser teacher = CurrentUserHolder.require();
        var activity = requireTeacherOwns(activityId);
        ActivityWrite write = activityWrite(activity, ifMatch, operationKey, "ANSWER_CREATE",
                Json.write(List.of(safe(items), publish)));
        var replay = replayWrite(activityId, write, AnswerKeyView.class);
        if (replay != null) return replay;
        validateActivityWrite(activity, write);
        if (items == null || items.isEmpty()) {
            throw ApiException.unprocessable(ErrorCodes.EMPTY_ANSWER_KEY, "答案版本至少需要一个题目项");
        }
        var context = answerContext(activity);
        var fixedSegments = Json.readList(activity.segmentPlan(), PlanSegment.class);
        var seen = new java.util.HashSet<String>();
        for (AnswerItemInput item : items) {
            if (item == null || item.itemKey() == null || item.itemKey().isBlank() || !seen.add(item.itemKey())) {
                throw ApiException.unprocessable(ErrorCodes.DUPLICATE_ITEM, "题目键重复或为空");
            }
            if (item.segmentId() != null && fixedSegments.stream().noneMatch(segment ->
                    item.segmentId().equals(segment.segmentId()) && item.itemKey().equals(segment.key()))) {
                throw ApiException.unprocessable(ErrorCodes.UNKNOWN_SEGMENT, "答案须引用本活动固定切割的片段");
            }
            if (!Boolean.FALSE.equals(item.enabled())) {
                assertAnswerable(context, item.itemKey(), item.dimension(), item.expectedValue());
            } else if (item.dimension() == null || !List.of("ELEMENT_LABEL", "RELATION_KEY", "RELATION_DIRECTION",
                    "RELATION_MEMBER", "BOUNDARY").contains(item.dimension())) {
                throw unanswerableItem(item.itemKey(), item.dimension(), "未知题目维度");
            }
        }
        int version = repository.nextAnswerVersion(activityId);
        UUID keyId = UUID.randomUUID();
        repository.insertAnswerKey(new TeachingRepository.AnswerKeyRow(keyId, activityId, version,
                activity.guideVersionId(), "DRAFT", teacher.userId(), Instant.now()));
        for (AnswerItemInput item : items) {
            repository.insertAnswerItem(new TeachingRepository.AnswerItemRow(UUID.randomUUID(), keyId,
                    item.itemKey(), item.dimension(), Json.write(item.expectedValue()),
                    item.guideSection() == null ? "" : item.guideSection(),
                    item.enabled() == null || item.enabled()));
        }
        if (publish) {
            repository.publishAnswerKey(keyId);
            repository.setAnswerKey(activityId, keyId);
        } else {
            repository.bumpActivityRevision(activityId);
        }
        var result = answerKeyView(keyId, context, activity.standardSegVersionId())
                .withActivityRevision(activity.revision() + 1);
        saveWrite(activityId, write, keyId, "ANSWER_KEY", result);
        return result;
    }

    @Transactional
    public AnswerKeyView publishAnswerKey(UUID activityId, UUID answerKeyId, String ifMatch, String operationKey) {
        var activity = requireTeacherOwns(activityId);
        ActivityWrite write = activityWrite(activity, ifMatch, operationKey, "ANSWER_PUBLISH", answerKeyId.toString());
        var replay = replayWrite(activityId, write, AnswerKeyView.class);
        if (replay != null) return replay;
        validateActivityWrite(activity, write);
        var key = repository.lockAnswerKey(answerKeyId, activityId).orElseThrow(() ->
                repository.findAnswerKey(answerKeyId).isPresent()
                        ? ApiException.unprocessable(ErrorCodes.CROSS_ACTIVITY, "答案版本不属于本活动")
                        : ApiException.notFound("答案版本不存在"));
        var context = answerContext(activity);
        repository.answerItems(answerKeyId).stream().filter(TeachingRepository.AnswerItemRow::enabled).forEach(item ->
                assertAnswerable(context, item.itemKey(), item.dimension(), Json.readTree(item.expectedValue())));
        if ("PUBLISHED".equals(key.state()) && answerKeyId.equals(activity.answerKeyId())) {
            var result = answerKeyView(answerKeyId, context, activity.standardSegVersionId())
                    .withActivityRevision(activity.revision());
            saveWrite(activityId, write, answerKeyId, "ANSWER_KEY", result);
            return result;
        }
        if (!"DRAFT".equals(key.state())) {
            throw ApiException.conflict("ANSWER_ALREADY_PUBLISHED", "此答案版已发布，变更须创建新版本");
        }
        repository.publishAnswerKey(answerKeyId);
        repository.setAnswerKey(activityId, answerKeyId);
        var result = answerKeyView(answerKeyId, context, activity.standardSegVersionId())
                .withActivityRevision(activity.revision() + 1);
        saveWrite(activityId, write, answerKeyId, "ANSWER_KEY", result);
        return result;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<AnswerKeyView> answerVersions(UUID activityId, Integer version, String state, PageRequest page) {
        var activity = requireTeacherOwns(activityId);
        var context = answerContext(activity);
        if (state != null && !Set.of("DRAFT", "PUBLISHED", "RETIRED").contains(state)) {
            throw ApiException.badRequest("答案版本状态无效");
        }
        if (version != null && version < 1) throw ApiException.badRequest("答案版次必须为正整数");
        var items = repository.answerKeys(activityId, version, state, page.offset(), page.pageSize()).stream()
                .map(key -> answerKeyView(key.id(), context, activity.standardSegVersionId())).toList();
        return PageView.of(page, items, repository.countAnswerKeys(activityId, version, state));
    }

    public AnswerKeyView answerKey(UUID activityId) {
        TeachingRepository.ActivityRow activity = requireTeacherOwns(activityId);
        if (activity.answerKeyId() == null) {
            throw ApiException.notFound("尚未配置标准答案");
        }
        return answerKeyView(activity.answerKeyId(), answerContext(activity), activity.standardSegVersionId());
    }

    private AnswerKeyView answerKeyView(UUID keyId, AnswerContext context, UUID segVersionId) {
        var key = repository.findAnswerKey(keyId).orElseThrow(() -> ApiException.notFound("答案版本不存在"));
        List<ItemView> items = repository.answerItems(keyId).stream()
                .map(i -> {
                    String reason = i.enabled()
                            ? context.reason(i.itemKey(), i.dimension(), Json.readTree(i.expectedValue())) : null;
                    String status = !i.enabled() ? "NOT_CONFIGURED" : reason == null ? "ANSWERABLE" : "UNANSWERABLE";
                    return new ItemView(i.id().toString(), i.itemKey(), i.dimension(), i.expectedValue(),
                            i.guideSection(), i.enabled(), status, reason);
                })
                .toList();
        return new AnswerKeyView(key.id().toString(), key.activityId().toString(), key.versionNo(),
                key.state(), items, segVersionId, key.guideVersionId(), null);
    }

    private AnswerContext answerContext(TeachingRepository.ActivityRow activity) {
        var segments = Json.readList(activity.segmentPlan(), PlanSegment.class).stream()
                .map(PlanSegment::key).collect(Collectors.toSet());
        return new AnswerContext(segments, guides.ruleSet(activity.guideVersionId()));
    }

    private void assertAnswerable(AnswerContext context, String itemKey, String dimension, JsonNode expected) {
        String reason = context.reason(itemKey, dimension, expected);
        if (reason != null) {
            throw unanswerableItem(itemKey, dimension, reason);
        }
    }

    private ApiException unanswerableItem(String itemKey, String dimension, String reason) {
        return ApiException.unprocessable("UNANSWERABLE_ITEM", "题目 " + itemKey + " 不可作答：" + reason,
                List.of(Map.of("itemKey", itemKey, "dimension", dimension == null ? "" : dimension, "reason", reason)));
    }

    // ------------------------------------------------------------ 试标

    @Transactional(readOnly = true)
    public AttemptView getOwnAttempt(UUID activityId) {
        CurrentUser user = requireLearner(activityId, true);
        TeachingRepository.ActivityRow activity = repository.findActivity(activityId)
                .orElseThrow(() -> ApiException.notFound("教学活动不存在"));
        var attempt = repository.findAttempt(activityId, user.userId()).orElse(null);
        var snapshot = attempt != null && "SUBMITTED".equals(attempt.state())
                ? repository.latestSnapshot(attempt.id()).orElse(null) : null;
        return attemptView(activity, attempt, snapshot, repository.submissionHistory(activityId, user.userId()));
    }

    private AttemptView attemptView(TeachingRepository.ActivityRow activity, TeachingRepository.AttemptRow attempt,
                                    TeachingRepository.SnapshotRow snapshot,
                                    List<TeachingRepository.SubmissionHistory> history) {
        String activityId = activity.id().toString();
        List<PlanSegment> plan = Json.readList(activity.segmentPlan(), PlanSegment.class);
        String reasonText = scopes.scope(activity.scopeId()).reasonText();
        if (attempt == null) {
            return new AttemptView(activityId, "0", "DRAFT", false, plan, reasonText,
                    List.of(), List.of(), List.of(), null, null, null, null, null, null,
                    activity.standardSegVersionId(), 1, history);
        }
        boolean submitted = snapshot != null;
        var payload = Json.read(snapshot == null ? attempt.payload() : snapshot.payload(), TeachingAttemptPayload.class);
        var feedback = recordedFeedback(snapshot, activity);
        return new AttemptView(activityId, String.valueOf(attempt.revision()), attempt.state(),
                submitted, plan, reasonText, safe(payload.elements()), safe(payload.relationNodes()), safe(payload.roots()),
                snapshot == null ? null : snapshot.id(), snapshot == null ? null : snapshot.answerKeyId(),
                snapshot == null ? null : snapshot.answerVersion(), feedback.correct(), feedback.comparable(),
                feedback.historicalScore(), activity.standardSegVersionId(), attempt.attemptNo(), history);
    }

    @Transactional
    public AttemptView saveAttempt(UUID activityId, TeachingAttemptPayload payload, long expectedRevision,
                                   UUID segVersionId, boolean bodyOnlyRevision) {
        var activity = repository.lockActivityForAttempt(activityId).orElseThrow(() -> ApiException.notFound("教学活动不存在"));
        CurrentUser user = requireLearner(activityId, false);
        lockWorkspace(activityId, user);
        requireAttemptProtocol(activity, segVersionId, bodyOnlyRevision);
        requireOpenActivity(activity);
        List<PlanSegment> plan = Json.readList(activity.segmentPlan(), PlanSegment.class);
        requireActivitySegmentation(activity, segVersionId);
        validateAttempt(activity, payload, plan);

        var attempt = repository.lockAttempt(activityId, user.userId()).orElse(null);
        long currentRevision = attempt == null ? 0 : attempt.revision();
        if (expectedRevision != currentRevision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "试标草稿已在其他终端更新", currentRevision);
        }
        if (attempt != null && "SUBMITTED".equals(attempt.state())) {
            throw ApiException.conflict(ErrorCodes.ATTEMPT_SUBMITTED, "已提交的试标不可再修改");
        }
        String json = Json.write(payload);
        if (attempt == null) {
            repository.insertAttempt(UUID.randomUUID(), activityId, user.userId(), json, 1, 1);
        } else {
            repository.updateAttempt(attempt.id(), json);
        }
        return getOwnAttempt(activityId);
    }

    @Transactional
    public AttemptView restartAttempt(UUID activityId, long revision, UUID operationId) {
        var activity = repository.lockActivityForAttempt(activityId).orElseThrow(() -> ApiException.notFound("教学活动不存在"));
        CurrentUser learner = requireLearner(activityId, false);
        lockWorkspace(activityId, learner);
        String requestHash = Hashes.sha256("restart:" + revision);
        var existing = receipts.find(learner.userId(), "TEACHING_RESTART", activityId, operationId);
        if (!existing.isEmpty()) {
            var receipt = existing.getFirst();
            requireMatchingReceipt(requestHash, receipt);
            return Json.read(receipt.responseBody(), AttemptView.class);
        }
        requireOpenActivity(activity);
        var previous = repository.lockAttempt(activityId, learner.userId())
                .orElseThrow(() -> ApiException.conflict("NO_SUBMITTED_ATTEMPT", "提交试标后才可重新试标"));
        if (previous.revision() != revision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "试标已更新", previous.revision());
        }
        if (!"SUBMITTED".equals(previous.state())) {
            throw ApiException.conflict("ATTEMPT_IN_PROGRESS", "已有进行中的试标，继续编辑当前草稿");
        }
        UUID id = UUID.randomUUID();
        var empty = new TeachingAttemptPayload(TeachingAttemptPayload.currentSchemaVersion(), List.of(), List.of(), List.of());
        repository.insertAttempt(id, activityId, learner.userId(), Json.write(empty), revision + 1, previous.attemptNo() + 1);
        var result = getOwnAttempt(activityId);
        receipts.insert(learner.userId(), "TEACHING_RESTART", activityId, operationId, requestHash, id,
                "TRAINING_ATTEMPT", Json.write(result));
        return result;
    }

    @Transactional
    public Map<String, Object> submitAttempt(UUID activityId, long revision, UUID operationId, UUID segVersionId,
                                             boolean bodyOnlyRevision, boolean bodyOnlyOperation) {
        var activity = repository.lockActivityForAttempt(activityId).orElseThrow(() -> ApiException.notFound("教学活动不存在"));
        CurrentUser user = requireLearner(activityId, false);
        lockWorkspace(activityId, user);
        requireAttemptProtocol(activity, segVersionId, bodyOnlyRevision);
        if (activity.standardSegVersionId() != null && bodyOnlyOperation) {
            OperationReceipts.requireOperation(null);
        }
        if (operationId == null) {
            throw ApiException.invalid(ErrorCodes.MISSING_OPERATION_ID, "提交必须携带 operationId");
        }
        requireActivitySegmentation(activity, segVersionId);
        String requestHash = Hashes.sha256("TEACHING_SUBMIT:" + revision);
        var existing = receipts.find(user.userId(), "TEACHING", activityId, operationId);
        if (!existing.isEmpty()) {
            var receipt = existing.get(0);
            if (!requestHash.equals(receipt.requestHash())) {
                throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "同一操作编号不能用于不同的试标提交请求");
            }
            return Json.read(receipt.responseBody(), Map.class);
        }
        requireOpenActivity(activity);
        var attempt = repository.lockAttempt(activityId, user.userId())
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.NO_ATTEMPT, "尚未保存试标草稿"));
        if (attempt.revision() != revision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "试标草稿已更新", attempt.revision());
        }
        if ("SUBMITTED".equals(attempt.state())) {
            throw ApiException.conflict(ErrorCodes.ATTEMPT_SUBMITTED, "已提交的试标不能使用新操作编号重复提交");
        }
        TeachingAttemptPayload payload = Json.read(attempt.payload(), TeachingAttemptPayload.class);
        List<PlanSegment> plan = Json.readList(activity.segmentPlan(), PlanSegment.class);
        validateAttempt(activity, payload, plan);

        UUID snapshotId = UUID.randomUUID();
        String hash = Hashes.sha256(Json.write(payload));
        UUID keyId = activity.answerKeyId();
        if (keyId != null) {
            var key = repository.findAnswerKey(keyId).orElse(null);
            if (key == null || !"PUBLISHED".equals(key.state())) {
                keyId = null;
            }
        }
        repository.insertSnapshot(snapshotId, attempt.id(), keyId, Json.write(payload), hash);
        repository.markAttemptSubmitted(attempt.id());

        if (keyId != null) {
            var context = answerContext(activity);
            var specs = repository.answerItems(keyId).stream().filter(TeachingRepository.AnswerItemRow::enabled)
                    .filter(i -> context.reason(i.itemKey(), i.dimension(), Json.readTree(i.expectedValue())) == null)
                    .map(i -> new AnswerComparator.AnswerItemSpec(i.id().toString(), i.itemKey(),
                            i.dimension(), i.expectedValue(), i.guideSection(), i.enabled()))
                    .toList();
            AnswerComparator.Outcome outcome = comparator.compare(payload, specs);
            for (var item : outcome.items()) {
                repository.insertFeedback(UUID.randomUUID(), snapshotId, UUID.fromString(item.itemId()),
                        Json.write(Map.of("actual", item.actual(), "answerStatus", item.answerStatus())), item.correct(), item.difference(),
                        item.guideRef());
            }
        }
        Map<String, Object> result = Map.of("snapshotId", snapshotId.toString(), "state", "SUBMITTED", "contentHash", hash);
        receipts.insert(user.userId(), "TEACHING", activityId, operationId, requestHash, snapshotId,
                "TRAINING_SNAPSHOT", Json.write(result));
        return result;
    }

    // ------------------------------------------------------------ 反馈与汇总

    private record AuthorizedSubmission(TeachingRepository.SnapshotRow snapshot,
                                        TeachingRepository.AttemptRow attempt,
                                        TeachingRepository.ActivityRow activity) {}

    public List<FeedbackView> feedback(UUID snapshotId) {
        var submission = authorizedSubmission(snapshotId);
        return recordedFeedback(submission.snapshot(), submission.activity()).items();
    }

    public AttemptView submittedAttempt(UUID snapshotId) {
        var submission = authorizedSubmission(snapshotId);
        return attemptView(submission.activity(), submission.attempt(), submission.snapshot(), List.of());
    }

    private AuthorizedSubmission authorizedSubmission(UUID snapshotId) {
        CurrentUser user = auth.requireAuthenticated();
        var snapshot = repository.findSnapshot(snapshotId)
                .orElseThrow(() -> ApiException.notFound("试标提交不存在"));
        var attempt = repository.findAttemptById(snapshot.attemptId())
                .orElseThrow(() -> ApiException.notFound("试标记录不存在"));
        var activity = repository.findActivity(attempt.activityId())
                .orElseThrow(() -> ApiException.notFound("教学活动不存在"));
        boolean owner = attempt.learnerId().equals(user.userId());
        boolean teacher = activity.teacherId().equals(user.userId());
        if (!owner && !teacher) {
            throw ApiException.notFound("试标提交不存在");
        }
        if (teacher) {
            requireTeacherOwns(activity.id());
        } else {
            requireLearner(activity.id(), false);
        }
        return new AuthorizedSubmission(snapshot, attempt, activity);
    }

    private RecordedFeedback recordedFeedback(TeachingRepository.SnapshotRow snapshot,
                                              TeachingRepository.ActivityRow activity) {
        if (snapshot == null || snapshot.answerKeyId() == null) {
            return recordedFeedback(snapshot, List.of(), null);
        }
        return recordedFeedback(snapshot, repository.feedback(snapshot.id()), answerContext(activity));
    }

    private RecordedFeedback recordedFeedback(TeachingRepository.SnapshotRow snapshot,
                                              List<TeachingRepository.FeedbackRow> rows, AnswerContext context) {
        if (snapshot == null) {
            return new RecordedFeedback(List.of(), null, null, null, null, null, null);
        }
        Set<String> submittedRelations = null;
        List<FeedbackView> items = new ArrayList<>();
        int correct = 0;
        int comparable = 0;
        int answerable = 0;
        int answered = 0;
        int archivedCorrect = 0;
        int archivedComparable = 0;
        for (var row : rows) {
            var expectedValue = Json.readTree(row.expectedValue());
            var actualValue = row.actualValue() == null ? null : Json.readTree(row.actualValue());
            String actual = actualValue == null ? "" : actualValue.path("actual").asText("");
            String status;
            String difference = row.difference();
            Boolean itemCorrect = row.isCorrect();
            if (itemCorrect != null) {
                archivedComparable++;
                if (itemCorrect) {
                    archivedCorrect++;
                }
            }
            String reason = context.reason(row.itemKey(), row.dimension(), expectedValue);
            if (reason != null) {
                status = "UNANSWERABLE";
                difference = reason + "。本题不计分。";
                itemCorrect = null;
            } else {
                answerable++;
                if (itemCorrect == null) {
                    status = "NOT_RECORDED";
                    difference = "历史反馈未留存，本题不计分。";
                } else {
                    comparable++;
                    if (itemCorrect) {
                        correct++;
                    }
                    status = actualValue == null ? "" : actualValue.path("answerStatus").asText("");
                    if (status.isEmpty()) {
                        // Recover the display state and actual relation text from immutable evidence.
                        if (actual.isEmpty() || "（未标注）".equals(actual) || "（未建立该关系）".equals(actual)) {
                            if (("RELATION_KEY".equals(row.dimension()) || "RELATION_DIRECTION".equals(row.dimension()))
                                    && "（未建立该关系）".equals(actual)) {
                                if (submittedRelations == null) {
                                    submittedRelations = comparator.canonicalKeys(
                                            Json.read(snapshot.payload(), TeachingAttemptPayload.class));
                                }
                                if (!submittedRelations.isEmpty()) {
                                    actual = String.join("；", submittedRelations);
                                }
                            }
                            status = actual.isEmpty() || actual.startsWith("（未") ? "NOT_ANSWERED" : "ANSWERED";
                        } else {
                            status = "ANSWERED";
                        }
                    }
                    if ("ANSWERED".equals(status)) {
                        answered++;
                    }
                }
            }
            items.add(new FeedbackView(row.feedbackId(), row.itemKey(), row.dimension(), AnswerComparator.expectedText(row.dimension(), expectedValue),
                    actual, itemCorrect, difference, row.guideRef(), snapshot.answerKeyId(), snapshot.answerVersion(), status));
        }
        var historicalScore = archivedComparable == comparable ? null : new Score(archivedCorrect, archivedComparable);
        return new RecordedFeedback(items, comparable == 0 ? null : correct, comparable == 0 ? null : comparable,
                rows.size(), answerable, answered, historicalScore);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SummaryView summary(UUID activityId) {
        var activity = requireTeacherOwns(activityId);
        var roster = repository.learnerSubmissions(activityId);
        var names = users.displayNames(roster.stream().map(TeachingRepository.LearnerSubmission::learnerId)
                .collect(Collectors.toSet()));
        var activityFeedback = repository.activityFeedback(activityId);
        var context = answerContext(activity);
        List<SummaryRow> rows = new ArrayList<>();
        List<SummaryRow> formerRows = new ArrayList<>();
        int submitted = 0;
        for (var learner : roster) {
            var snapshot = learner.snapshot();
            var feedback = recordedFeedback(snapshot, snapshot == null ? List.of()
                    : activityFeedback.getOrDefault(snapshot.id(), List.of()), context);
            var differences = feedback.items().stream().filter(f -> !Boolean.TRUE.equals(f.correct())).toList();
            var row = new SummaryRow(learner.learnerId().toString(), names.getOrDefault(learner.learnerId(), "未知账号"),
                    learner.submitted() ? "SUBMITTED" : "NOT_SUBMITTED", feedback.correct(), feedback.comparable(),
                    snapshot == null ? null : snapshot.answerKeyId(), snapshot == null ? null : snapshot.answerVersion(),
                    differences, feedback.configured(), feedback.answerable(), feedback.answered(), feedback.historicalScore());
            if (learner.active()) {
                rows.add(row);
                if (learner.submitted()) {
                    submitted++;
                }
            } else {
                formerRows.add(row);
            }
        }
        return new SummaryView(activityId.toString(), activity.name(), rows.size(), submitted,
                repository.countAttempts(activityId, "SUBMITTED"), rows, formerRows,
                "每位学习者显示最近一次提交及其答案版次。累计已提交人数包含已移除成员。");
    }

    @Transactional
    public TeachingRepository.NoteRow addNote(UUID activityId, String kind, String content,
                                              List<String> sourceFeedbackIds, UUID operationId) {
        return saveNote(activityId, null, null, kind, content, sourceFeedbackIds, operationId);
    }

    @Transactional
    public TeachingRepository.NoteRow reviseNote(UUID activityId, UUID issueId, long version, String content,
                                                 List<String> sourceFeedbackIds, UUID operationId) {
        return saveNote(activityId, issueId, version, null, content, sourceFeedbackIds, operationId);
    }

    private TeachingRepository.NoteRow saveNote(UUID activityId, UUID issueId, Long expectedVersion,
                                                String kind, String content, List<String> sourceFeedbackIds,
                                                UUID operationId) {
        var activity = requireTeacherOwns(activityId);
        UUID teacher = CurrentUserHolder.require().userId();
        if (issueId == null) {
            requireNoteKind(kind);
        }
        if (content == null || content.isBlank()) {
            throw ApiException.invalid(ErrorCodes.EMPTY_NOTE, "内容不能为空");
        }
        var sourceIds = feedbackSourceIds(sourceFeedbackIds);
        String sources = Json.write(sourceIds);
        String requestHash = issueId == null
                ? Hashes.sha256(Json.write(List.of(kind, content.trim(), sources)))
                : Hashes.sha256(Json.write(List.of(issueId, expectedVersion, content.trim(), sources)));
        var existing = receipts.find(teacher, "TEACHING_NOTE", activityId, operationId);
        if (!existing.isEmpty()) {
            var receipt = existing.getFirst();
            requireMatchingReceipt(requestHash, receipt);
            if (receipt.responseBody() != null) {
                return Json.read(receipt.responseBody(), TeachingRepository.NoteRow.class);
            }
            return findNoteVersions(activityId, receipt.resultId()).getLast();
        }
        requireOpenActivity(activity);
        var previous = issueId == null ? null : findNoteVersions(activityId, issueId).getFirst();
        if (previous != null && previous.version() != expectedVersion) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "教学笔记已有新修订", previous.version());
        }
        if (!sourceIds.isEmpty() && repository.countFeedbackSources(activityId, sources) != sourceIds.size()) {
            throw invalidNoteSource();
        }
        UUID id = UUID.randomUUID();
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var note = new TeachingRepository.NoteRow(id, previous == null ? id : previous.issueId(),
                previous == null ? 1 : previous.version() + 1, previous == null ? null : previous.id(),
                previous == null ? kind : previous.noteKind(), content.trim(), sourceIds,
                previous == null ? teacher : previous.createdBy(), previous == null ? now : previous.createdAt(),
                teacher, now, true);
        repository.insertNote(activityId, note);
        receipts.insert(teacher, "TEACHING_NOTE", activityId, operationId, requestHash, id, "TEACHING_NOTE",
                Json.write(note));
        return note;
    }

    private static void requireNoteKind(String kind) {
        if (!"DIFFICULT_ITEM".equals(kind) && !"CALIBRATION_SUGGESTION".equals(kind)) {
            throw ApiException.invalid(ErrorCodes.INVALID_NOTE_KIND, "笔记类型只能为疑难题目或校准建议");
        }
    }

    private static List<String> feedbackSourceIds(List<String> sourceFeedbackIds) {
        var sourceIds = new java.util.LinkedHashSet<UUID>();
        for (String rawId : safe(sourceFeedbackIds)) {
            try {
                if (rawId == null) throw invalidNoteSource();
                UUID parsed = UUID.fromString(rawId);
                if (!parsed.toString().equalsIgnoreCase(rawId)) throw invalidNoteSource();
                sourceIds.add(parsed);
            } catch (IllegalArgumentException invalidId) {
                throw invalidNoteSource();
            }
        }
        return sourceIds.stream().sorted().map(UUID::toString).toList();
    }

    private static ApiException invalidNoteSource() {
        return ApiException.unprocessable("INVALID_NOTE_FEEDBACK_SOURCE", "教学笔记须引用本活动已有的分项反馈");
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<TeachingRepository.NoteRow> notes(UUID activityId, String kind, PageRequest page) {
        requireTeacherOwns(activityId);
        if (kind != null) requireNoteKind(kind);
        return PageView.of(page, repository.notes(activityId, kind, page.offset(), page.pageSize()),
                repository.countNotes(activityId, kind));
    }

    public List<TeachingRepository.NoteRow> noteVersions(UUID activityId, UUID issueId) {
        requireTeacherOwns(activityId);
        return findNoteVersions(activityId, issueId);
    }

    private List<TeachingRepository.NoteRow> findNoteVersions(UUID activityId, UUID issueId) {
        var versions = repository.noteVersions(activityId, issueId);
        if (versions.isEmpty()) throw ApiException.notFound("教学笔记不存在");
        return versions;
    }

    // ------------------------------------------------------------ 校验

    private record ActivityWrite(String kind, long revision, UUID operationId, String requestHash) {}

    private ActivityWrite activityWrite(TeachingRepository.ActivityRow activity, String ifMatch, String key,
                                        String kind, String body) {
        if (activity.standardSegVersionId() == null && ifMatch == null && key == null) return null;
        long revision = IfMatch.require(ifMatch);
        return new ActivityWrite(kind, revision, OperationReceipts.requireOperation(key),
                Hashes.sha256(Json.write(List.of(revision, body))));
    }

    private <T> T replayWrite(UUID activityId, ActivityWrite write, Class<T> type) {
        if (write == null) return null;
        var prior = receipts.find(CurrentUserHolder.require().userId(), write.kind(), activityId, write.operationId());
        if (prior.isEmpty()) return null;
        requireMatchingReceipt(write.requestHash(), prior.getFirst());
        return Json.read(prior.getFirst().responseBody(), type);
    }

    private void saveWrite(UUID activityId, ActivityWrite write, UUID resultId, String resultKind, Object body) {
        if (write != null) {
            receipts.insert(CurrentUserHolder.require().userId(), write.kind(), activityId, write.operationId(),
                    write.requestHash(), resultId, resultKind, Json.write(body));
        }
    }

    private void validateActivityWrite(TeachingRepository.ActivityRow activity, ActivityWrite write) {
        requireOpenActivity(activity);
        if (write != null && activity.revision() != write.revision()) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "教学活动已更新", activity.revision());
        }
    }


    private void requireOpenActivity(TeachingRepository.ActivityRow activity) {
        if (!"OPEN".equals(activity.state())) {
            throw ApiException.conflict("ACTIVITY_CLOSED", "教学活动已归档，只能查看历史记录");
        }
    }

    private static void requireMatchingReceipt(String requestHash, ReceiptRepository.Receipt receipt) {
        if (!receipt.requestHash().equals(requestHash)) {
            throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "此操作键已用于其他请求");
        }
    }

    private void requireActivitySegmentation(TeachingRepository.ActivityRow activity, UUID segVersionId) {
        if (segVersionId != null && !segVersionId.equals(activity.standardSegVersionId())) {
            throw ApiException.conflict("TEACHING_SEGMENTATION_MISMATCH", "试标须使用该活动固定的标准切割");
        }
    }

    private static void requireAttemptProtocol(TeachingRepository.ActivityRow activity, UUID segVersionId,
                                               boolean bodyOnlyRevision) {
        if (activity.standardSegVersionId() != null) {
            if (bodyOnlyRevision) IfMatch.require(null);
            if (segVersionId == null) {
                throw ApiException.unprocessable("MISSING_TEACHING_SEGMENTATION", "须提供本活动固定的标准切割版本");
            }
        }
    }

    private void lockWorkspace(UUID activityId, CurrentUser user) {
        receipts.lock(user.userId(), "TEACHING_WORKSPACE", activityId, user.userId());
    }

    private void validateAttempt(TeachingRepository.ActivityRow activity, TeachingAttemptPayload payload,
                                 List<PlanSegment> plan) {
        if (payload == null) {
            throw ApiException.invalid(ErrorCodes.EMPTY_ATTEMPT, "试标载荷不能为空");
        }
        GuideRuleSet guide = guides.ruleSet(activity.guideVersionId());
        Set<String> keys = new java.util.LinkedHashSet<>();
        for (PlanSegment s : plan) {
            keys.add(s.key());
        }
        Map<String, String> labels = new LinkedHashMap<>();
        for (TeachingAttemptPayload.ElementAnswer e : safe(payload.elements())) {
            if (e.segmentKey() == null || !keys.contains(e.segmentKey())) {
                throw ApiException.unprocessable(ErrorCodes.UNKNOWN_SEGMENT, "试标引用了不存在的片段键");
            }
            if (e.labelCode() != null && !e.labelCode().isBlank()) {
                if (!guide.hasLabel(e.labelCode())) {
                    throw ApiException.unprocessable(ErrorCodes.UNKNOWN_LABEL, "未知标签: " + e.labelCode());
                }
                labels.put(e.segmentKey(), e.labelCode());
            }
        }
        var argumentPayload = comparator.toArgumentPayload(payload);
        ValidationResult result = validator.validate(argumentPayload, guide, labels, true, true);
        if (!result.ok()) {
            throw ApiException.unprocessable(ErrorCodes.RELATION_INVALID, "试标关系结构校验未通过",
                    result.errors().stream().map(ValidationResult.Issue::toDetails).toList());
        }
    }

    private CurrentUser requireLearner(UUID activityId, boolean allowTeacherPreview) {
        CurrentUser user = auth.requireAuthenticated();
        TeachingRepository.ActivityRow activity = repository.findActivity(activityId)
                .orElseThrow(() -> ApiException.notFound("教学活动不存在"));
        boolean teacherPreview = allowTeacherPreview && activity.teacherId().equals(user.userId())
                && user.roles().contains("TEACHER");
        if (!teacherPreview && !hasLearningEligibility(activityId, user, isWriteTransaction())) {
            throw ApiException.forbidden("当前账号已不具备该活动所需学习角色");
        }
        return user;
    }

    private boolean hasLearningEligibility(UUID activityId, CurrentUser user) {
        return hasLearningEligibility(activityId, user, false);
    }

    private boolean hasLearningEligibility(UUID activityId, CurrentUser user, boolean lockRole) {
        return repository.activeMember(activityId, user.userId()).map(member -> {
            String role = "STUDENT".equals(member.eligibility()) ? "STUDENT" : "ANNOTATOR";
            return user.roles().contains(role) && (!lockRole || roles.lockActiveRole(user.userId(), role));
        }).orElse(false);
    }

    private TeachingRepository.ActivityRow requireTeacherOwns(UUID activityId) {
        CurrentUser user = auth.requireRole(com.nju.lawarg.identity.domain.RoleCode.TEACHER);
        boolean writeTransaction = isWriteTransaction();
        if (writeTransaction && !roles.lockActiveRole(user.userId(), "TEACHER")) {
            throw ApiException.forbidden("当前账号已不具备教师权限");
        }
        TeachingRepository.ActivityRow activity = (writeTransaction ? repository.lockActivity(activityId)
                : repository.findActivity(activityId))
                .orElseThrow(() -> ApiException.notFound("教学活动不存在"));
        if (!activity.teacherId().equals(user.userId())) {
            throw ApiException.forbidden("只能管理本人负责的教学活动");
        }
        return activity;
    }

    private static boolean isWriteTransaction() {
        return TransactionSynchronizationManager.isActualTransactionActive()
                && !TransactionSynchronizationManager.isCurrentTransactionReadOnly();
    }

    private static <T> List<T> safe(List<T> list) {
        return list == null ? List.of() : list;
    }
}
