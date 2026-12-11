package com.nju.lawarg.teaching.application;

import com.nju.lawarg.common.ErrorCodes;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.argument.application.RelationValidator;
import com.nju.lawarg.argument.application.ValidationResult;
import com.nju.lawarg.annotation.infrastructure.ReceiptRepository;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.common.IdempotencyKey;
import com.nju.lawarg.common.Json;
import com.nju.lawarg.common.port.ScopeReadPort;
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

    public record AnswerKeyView(String id, String activityId, int versionNo, String state,
                                List<ItemView> items) {
    }

    public record AttemptView(String activityId, String revision, String state, boolean submitted,
                              List<PlanSegment> segments, String reasonText,
                              List<TeachingAttemptPayload.ElementAnswer> elements,
                              List<TeachingAttemptPayload.RelationAnswer> relationNodes,
                              List<String> roots, UUID snapshotId, UUID answerKeyId, Integer answerVersion,
                              Integer correct, Integer comparable, Score historicalScore, UUID standardSegVersionId) {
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
    private final ScopeReadPort scopes;
    private final GuideService guides;
    private final TeachingRepository repository;
    private final RelationValidator validator;
    private final AnswerComparator comparator;
    private final ReceiptRepository receipts;

    public TeachingService(AuthorizationPolicy auth, UserDirectoryPort users,
                           ScopeReadPort scopes, GuideService guides, TeachingRepository repository,
                           RelationValidator validator, AnswerComparator comparator, ReceiptRepository receipts) {
        this.auth = auth;
        this.users = users;
        this.scopes = scopes;
        this.guides = guides;
        this.repository = repository;
        this.validator = validator;
        this.comparator = comparator;
        this.receipts = receipts;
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
        UUID operationId = IdempotencyKey.resolve(operationKey, null);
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

        var sample = repository.lockPublishedDemo(demoFinalSnapshotId).orElseThrow(() ->
                ApiException.conflict("DEMO_SOURCE_CHANGED", "示范已更新或尚未发布，请重新选择教学素材"));
        if ((demoTaskId != null && !demoTaskId.equals(sample.taskId()))
                || (requestedSegVersionId != null && !requestedSegVersionId.equals(sample.segVersionId()))
                || (scopeId != null && !scopeId.equals(sample.scopeId()))
                || (guideVersionId != null && !guideVersionId.equals(sample.guideVersionId()))) {
            throw ApiException.conflict("DEMO_SOURCE_CHANGED", "示范版本已更新，请重新选择教学素材");
        }
        var segments = repository.demoSegments(sample.segVersionId()).stream()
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

    public List<ActivityView> list() {
        CurrentUser user = auth.requireAuthenticated();
        List<UUID> ids = new ArrayList<>();
        if (user.roles().contains("TEACHER")) {
            repository.activitiesByTeacher(user.userId()).forEach(a -> ids.add(a.id()));
        }
        repository.activitiesForLearner(user.userId()).forEach(a -> {
            if (hasLearningEligibility(a.id(), user) && !ids.contains(a.id())) {
                ids.add(a.id());
            }
        });
        return ids.stream().map(this::view).toList();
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
        for (var m : roster) {
            String name = names.getOrDefault(m.learnerId(), "未知账号");
            members.add(new MemberView(m.learnerId().toString(), name, m.eligibility(),
                    m.endedAt() == null));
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
        int memberCount = (int) members.stream().filter(MemberView::active).count();
        int submitted = repository.countAttempts(activityId, "SUBMITTED");
        String myRole = isTeacher ? "TEACHER" : "LEARNER";
        return new ActivityView(activityId.toString(), activity.name(), activity.teacherId().toString(),
                users.find(activity.teacherId()).map(UserDirectoryPort.UserSummary::displayName)
                        .orElse("未知"), activity.scopeId().toString(), scopes.scope(activity.scopeId()).documentTitle(),
                scopes.scope(activity.scopeId()).documentType(), guideVersionId, activity.state(),
                activity.revision(), isTeacher && activity.answerKeyId() != null ? activity.answerKeyId().toString() : null,
                answerVersion, answerPublished, members, segments, memberCount, submitted, myRole,
                activity.demoTaskId(), activity.demoFinalSnapshotId(), activity.standardSegVersionId());
    }

    @Transactional
    public void changeMembers(UUID activityId, List<UUID> add, List<UUID> remove) {
        CurrentUser user = CurrentUserHolder.require();
        TeachingRepository.ActivityRow activity = requireTeacherOwns(activityId);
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
                                  String guideSection, Boolean enabled) {
    }

    @Transactional
    public AnswerKeyView createAnswerKey(UUID activityId, List<AnswerItemInput> items) {
        CurrentUser teacher = CurrentUserHolder.require();
        var activity = requireTeacherOwns(activityId);
        if (items == null || items.isEmpty()) {
            throw ApiException.unprocessable(ErrorCodes.EMPTY_ANSWER_KEY, "答案版本至少需要一个题目项");
        }
        var context = answerContext(activity);
        var seen = new java.util.HashSet<String>();
        for (AnswerItemInput item : items) {
            if (item == null || item.itemKey() == null || item.itemKey().isBlank() || !seen.add(item.itemKey())) {
                throw ApiException.unprocessable(ErrorCodes.DUPLICATE_ITEM, "题目键重复或为空");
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
        // A draft must not displace the published version used by submissions.
        if (activity.answerKeyId() == null
                || repository.findAnswerKey(activity.answerKeyId()).map(k -> "DRAFT".equals(k.state())).orElse(false)) {
            repository.setAnswerKey(activityId, keyId);
        }
        return answerKeyView(keyId, context);
    }

    @Transactional
    public AnswerKeyView publishAnswerKey(UUID activityId, UUID answerKeyId) {
        var activity = requireTeacherOwns(activityId);
        var key = repository.lockAnswerKey(answerKeyId, activityId).orElseThrow(() ->
                repository.findAnswerKey(answerKeyId).isPresent()
                        ? ApiException.unprocessable(ErrorCodes.CROSS_ACTIVITY, "答案版本不属于本活动")
                        : ApiException.notFound("答案版本不存在"));
        var context = answerContext(activity);
        repository.answerItems(answerKeyId).stream().filter(TeachingRepository.AnswerItemRow::enabled).forEach(item ->
                assertAnswerable(context, item.itemKey(), item.dimension(), Json.readTree(item.expectedValue())));
        if ("PUBLISHED".equals(key.state()) && answerKeyId.equals(activity.answerKeyId())) {
            return answerKeyView(answerKeyId, context);
        }
        if (!"DRAFT".equals(key.state())) {
            throw ApiException.conflict("ANSWER_ALREADY_PUBLISHED", "此答案版已发布，变更须创建新版本");
        }
        repository.publishAnswerKey(answerKeyId);
        repository.setAnswerKey(activityId, answerKeyId);
        return answerKeyView(answerKeyId, context);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<AnswerKeyView> answerVersions(UUID activityId) {
        var context = answerContext(requireTeacherOwns(activityId));
        return repository.answerKeys(activityId).stream().map(key -> answerKeyView(key.id(), context)).toList();
    }

    public AnswerKeyView answerKey(UUID activityId) {
        TeachingRepository.ActivityRow activity = requireTeacherOwns(activityId);
        if (activity.answerKeyId() == null) {
            throw ApiException.notFound("尚未配置标准答案");
        }
        return answerKeyView(activity.answerKeyId(), answerContext(activity));
    }

    private AnswerKeyView answerKeyView(UUID keyId, AnswerContext context) {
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
                key.state(), items);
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

    public AttemptView getOwnAttempt(UUID activityId) {
        CurrentUser user = requireLearner(activityId, true);
        TeachingRepository.ActivityRow activity = repository.findActivity(activityId)
                .orElseThrow(() -> ApiException.notFound("教学活动不存在"));
        var attempt = repository.findAttempt(activityId, user.userId()).orElse(null);
        List<PlanSegment> plan = Json.readList(activity.segmentPlan(), PlanSegment.class);
        String reasonText = scopes.scope(activity.scopeId()).reasonText();
        if (attempt == null) {
            return new AttemptView(activityId.toString(), "0", "DRAFT", false, plan, reasonText,
                    List.of(), List.of(), List.of(), null, null, null, null, null, null, activity.standardSegVersionId());
        }
        boolean submitted = "SUBMITTED".equals(attempt.state());
        var snapshot = submitted ? repository.latestSnapshot(attempt.id()).orElse(null) : null;
        var payload = Json.read(snapshot == null ? attempt.payload() : snapshot.payload(), TeachingAttemptPayload.class);
        var feedback = recordedFeedback(snapshot, activity);
        return new AttemptView(activityId.toString(), String.valueOf(attempt.revision()), attempt.state(),
                submitted, plan, reasonText, payload.elements(), payload.relationNodes(), payload.roots(),
                snapshot == null ? null : snapshot.id(), snapshot == null ? null : snapshot.answerKeyId(),
                snapshot == null ? null : snapshot.answerVersion(), feedback.correct(), feedback.comparable(),
                feedback.historicalScore(), activity.standardSegVersionId());
    }

    @Transactional
    public AttemptView saveAttempt(UUID activityId, TeachingAttemptPayload payload, long expectedRevision, UUID segVersionId) {
        repository.lockActivity(activityId).orElseThrow(() -> ApiException.notFound("教学活动不存在"));
        CurrentUser user = requireLearner(activityId, false);
        TeachingRepository.ActivityRow activity = repository.findActivity(activityId)
                .orElseThrow(() -> ApiException.notFound("教学活动不存在"));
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
            repository.insertAttempt(UUID.randomUUID(), activityId, user.userId(), json);
        } else {
            repository.updateAttempt(attempt.id(), json);
        }
        return getOwnAttempt(activityId);
    }

    @Transactional
    public Map<String, Object> submitAttempt(UUID activityId, long revision, UUID operationId, UUID segVersionId) {
        repository.lockActivity(activityId).orElseThrow(() -> ApiException.notFound("教学活动不存在"));
        CurrentUser user = requireLearner(activityId, false);
        TeachingRepository.ActivityRow activity = repository.findActivity(activityId)
                .orElseThrow(() -> ApiException.notFound("教学活动不存在"));
        var attempt = repository.lockAttempt(activityId, user.userId())
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.NO_ATTEMPT, "尚未保存试标草稿"));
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

    public List<FeedbackView> feedback(UUID snapshotId) {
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
        return recordedFeedback(snapshot, activity).items();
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
                "一致项与可比项取自提交时记录的分项反馈。累计已提交人数包含已移除成员的历史提交。");
    }

    @Transactional
    public Map<String, Object> addNote(UUID activityId, String kind, String content,
                                       List<String> sourceFeedbackIds, UUID operationId) {
        CurrentUser teacher = CurrentUserHolder.require();
        requireTeacherOwns(activityId);
        if (!List.of("DIFFICULT_ITEM", "CALIBRATION_SUGGESTION").contains(kind)) {
            throw ApiException.invalid(ErrorCodes.INVALID_NOTE_KIND, "笔记类型只能为疑难题目或校准建议");
        }
        if (content == null || content.isBlank()) {
            throw ApiException.invalid(ErrorCodes.EMPTY_NOTE, "内容不能为空");
        }
        var sourceIds = new java.util.LinkedHashSet<UUID>();
        for (String rawId : safe(sourceFeedbackIds)) {
            try {
                if (rawId == null) {
                    throw new IllegalArgumentException();
                }
                sourceIds.add(UUID.fromString(rawId));
            } catch (IllegalArgumentException invalidId) {
                throw ApiException.unprocessable("INVALID_NOTE_FEEDBACK_SOURCE", "教学笔记须引用本活动已有的分项反馈");
            }
        }
        String sources = Json.write(sourceIds.stream().sorted().toList());
        String requestHash = Hashes.sha256(Json.write(List.of(kind, content.trim(), sources)));
        var existing = receipts.find(teacher.userId(), "TEACHING_NOTE", activityId, operationId);
        if (!existing.isEmpty()) {
            var receipt = existing.getFirst();
            if (!receipt.requestHash().equals(requestHash)) {
                throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "此操作键已用于其他教学笔记");
            }
            return Map.of("id", receipt.resultId().toString(), "noteKind", kind);
        }
        if (!sourceIds.isEmpty() && repository.countFeedbackSources(activityId, sources) != sourceIds.size()) {
            throw ApiException.unprocessable("INVALID_NOTE_FEEDBACK_SOURCE", "教学笔记须引用本活动已有的分项反馈");
        }
        UUID id = UUID.randomUUID();
        repository.insertNote(id, activityId, sources, kind, content.trim(), teacher.userId());
        receipts.insert(teacher.userId(), "TEACHING_NOTE", activityId, operationId, requestHash, id, "TEACHING_NOTE");
        return Map.of("id", id.toString(), "noteKind", kind);
    }

    public List<Map<String, Object>> notes(UUID activityId) {
        requireTeacherOwns(activityId);
        return repository.notes(activityId);
    }

    // ------------------------------------------------------------ 校验

    private void requireActivitySegmentation(TeachingRepository.ActivityRow activity, UUID segVersionId) {
        if (segVersionId != null && !segVersionId.equals(activity.standardSegVersionId())) {
            throw ApiException.conflict("TEACHING_SEGMENTATION_MISMATCH", "试标须使用该活动固定的标准切割");
        }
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
        if (!teacherPreview && !hasLearningEligibility(activityId, user)) {
            throw ApiException.forbidden("当前账号已不具备该活动所需学习角色");
        }
        return user;
    }

    private boolean hasLearningEligibility(UUID activityId, CurrentUser user) {
        return repository.activeMember(activityId, user.userId()).map(member ->
                ("STUDENT".equals(member.eligibility()) && user.roles().contains("STUDENT"))
                        || ("TRAINED_ANNOTATOR".equals(member.eligibility()) && user.roles().contains("ANNOTATOR")))
                .orElse(false);
    }

    private TeachingRepository.ActivityRow requireTeacherOwns(UUID activityId) {
        CurrentUser user = auth.requireRole(com.nju.lawarg.identity.domain.RoleCode.TEACHER);
        boolean writeTransaction = TransactionSynchronizationManager.isActualTransactionActive()
                && !TransactionSynchronizationManager.isCurrentTransactionReadOnly();
        TeachingRepository.ActivityRow activity = (writeTransaction ? repository.lockActivity(activityId)
                : repository.findActivity(activityId))
                .orElseThrow(() -> ApiException.notFound("教学活动不存在"));
        if (!activity.teacherId().equals(user.userId())) {
            throw ApiException.forbidden("只能管理本人负责的教学活动");
        }
        return activity;
    }

    private static <T> List<T> safe(List<T> list) {
        return list == null ? List.of() : list;
    }
}
