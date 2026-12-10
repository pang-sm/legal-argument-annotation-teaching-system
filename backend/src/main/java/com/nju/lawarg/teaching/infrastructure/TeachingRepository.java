package com.nju.lawarg.teaching.infrastructure;

import com.nju.lawarg.common.Json;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TeachingRepository {

    public record ActivityRow(UUID id, String name, UUID teacherId, UUID scopeId, UUID guideVersionId,
                              UUID answerKeyId, String state, long revision, String segmentPlan,
                              Instant createdAt) {
    }

    public record MemberRow(UUID id, UUID activityId, UUID learnerId, String eligibility,
                            Instant joinedAt, Instant endedAt) {
    }

    public record AnswerKeyRow(UUID id, UUID activityId, int versionNo, UUID guideVersionId,
                               String state, UUID confirmedBy, Instant createdAt) {
    }

    public record AnswerItemRow(UUID id, UUID answerKeyId, String itemKey, String dimension,
                                String expectedValue, String guideSection, boolean enabled) {
    }

    public record AttemptRow(UUID id, UUID activityId, UUID learnerId, String payload, long revision,
                             String state, Instant updatedAt) {
    }

    public record SnapshotRow(UUID id, UUID attemptId, UUID answerKeyId, String payload,
                              String contentHash, Instant submittedAt) {
    }

    public record FeedbackRow(UUID id, UUID trainingSnapshotId, UUID answerItemId, String actualValue,
                              Boolean isCorrect, String difference, String guideRef) {
    }

    private static final RowMapper<ActivityRow> ACTIVITY_MAPPER = (rs, i) -> new ActivityRow(
            rs.getObject("id", UUID.class), rs.getString("name"),
            rs.getObject("teacher_id", UUID.class), rs.getObject("scope_id", UUID.class),
            rs.getObject("guide_version_id", UUID.class), rs.getObject("answer_key_id", UUID.class),
            rs.getString("state"), rs.getLong("revision"), rs.getString("segment_plan"),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbc;

    public TeachingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------ 活动

    public void insertActivity(ActivityRow row) {
        jdbc.update("""
                insert into teaching_activity (id, name, teacher_id, scope_id, guide_version_id,
                                               state, revision, segment_plan)
                values (?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                """, row.id(), row.name(), row.teacherId(), row.scopeId(), row.guideVersionId(),
                row.state(), row.revision(), row.segmentPlan());
    }

    public Optional<ActivityRow> findActivity(UUID id) {
        return jdbc.query("select * from teaching_activity where id = ?", ACTIVITY_MAPPER, id)
                .stream().findFirst();
    }

    /** Locks exist even before the learner's first draft, unlike SELECT on an absent attempt. */
    public Optional<ActivityRow> lockActivity(UUID id) {
        return jdbc.query("select * from teaching_activity where id = ? for update", ACTIVITY_MAPPER, id)
                .stream().findFirst();
    }

    public List<ActivityRow> activitiesByTeacher(UUID teacherId) {
        return jdbc.query("select * from teaching_activity where teacher_id = ? order by created_at desc",
                ACTIVITY_MAPPER, teacherId);
    }

    public List<ActivityRow> activitiesForLearner(UUID learnerId) {
        return jdbc.query("""
                select a.* from teaching_activity a
                join activity_member m on m.activity_id = a.id and m.ended_at is null
                where m.learner_id = ? order by a.created_at desc
                """, ACTIVITY_MAPPER, learnerId);
    }

    public void setAnswerKey(UUID activityId, UUID answerKeyId) {
        jdbc.update("update teaching_activity set answer_key_id = ?, revision = revision + 1, "
                + "updated_at = now() where id = ?", answerKeyId, activityId);
    }

    public void setState(UUID activityId, String state) {
        jdbc.update("update teaching_activity set state = ?, revision = revision + 1, updated_at = now() "
                + "where id = ?", state, activityId);
    }

    // ------------------------------------------------------------ 成员

    public void addMember(UUID activityId, UUID learnerId, String eligibility) {
        jdbc.update("insert into activity_member (id, activity_id, learner_id, eligibility) "
                + "values (?, ?, ?, ?)", UUID.randomUUID(), activityId, learnerId, eligibility);
    }

    public int endMember(UUID activityId, UUID learnerId) {
        return jdbc.update("update activity_member set ended_at = now() "
                + "where activity_id = ? and learner_id = ? and ended_at is null", activityId, learnerId);
    }

    public List<MemberRow> members(UUID activityId) {
        return jdbc.query("select * from activity_member where activity_id = ? order by joined_at",
                (rs, i) -> new MemberRow(
                        rs.getObject("id", UUID.class), rs.getObject("activity_id", UUID.class),
                        rs.getObject("learner_id", UUID.class), rs.getString("eligibility"),
                        rs.getTimestamp("joined_at").toInstant(),
                        rs.getTimestamp("ended_at") == null ? null : rs.getTimestamp("ended_at").toInstant()),
                activityId);
    }

    public Optional<MemberRow> activeMember(UUID activityId, UUID learnerId) {
        return jdbc.query("select * from activity_member where activity_id = ? and learner_id = ? "
                        + "and ended_at is null",
                (rs, i) -> new MemberRow(
                        rs.getObject("id", UUID.class), rs.getObject("activity_id", UUID.class),
                        rs.getObject("learner_id", UUID.class), rs.getString("eligibility"),
                        rs.getTimestamp("joined_at").toInstant(), null),
                activityId, learnerId).stream().findFirst();
    }

    // ------------------------------------------------------------ 答案

    public void insertAnswerKey(AnswerKeyRow row) {
        jdbc.update("""
                insert into answer_key_version (id, activity_id, version_no, guide_version_id, state, confirmed_by)
                values (?, ?, ?, ?, ?, ?)
                """, row.id(), row.activityId(), row.versionNo(), row.guideVersionId(),
                row.state(), row.confirmedBy());
    }

    public Optional<AnswerKeyRow> findAnswerKey(UUID id) {
        return jdbc.query("select * from answer_key_version where id = ?",
                (rs, i) -> new AnswerKeyRow(
                        rs.getObject("id", UUID.class), rs.getObject("activity_id", UUID.class),
                        rs.getInt("version_no"), rs.getObject("guide_version_id", UUID.class),
                        rs.getString("state"), rs.getObject("confirmed_by", UUID.class),
                        rs.getTimestamp("created_at").toInstant()),
                id).stream().findFirst();
    }

    public List<AnswerKeyRow> answerKeys(UUID activityId) {
        return jdbc.query("select * from answer_key_version where activity_id = ? order by version_no desc",
                (rs, i) -> new AnswerKeyRow(
                        rs.getObject("id", UUID.class), rs.getObject("activity_id", UUID.class),
                        rs.getInt("version_no"), rs.getObject("guide_version_id", UUID.class),
                        rs.getString("state"), rs.getObject("confirmed_by", UUID.class),
                        rs.getTimestamp("created_at").toInstant()),
                activityId);
    }

    public int nextAnswerVersion(UUID activityId) {
        Integer n = jdbc.queryForObject("select coalesce(max(version_no), 0) + 1 from answer_key_version "
                + "where activity_id = ?", Integer.class, activityId);
        return n == null ? 1 : n;
    }

    public void insertAnswerItem(AnswerItemRow item) {
        jdbc.update("""
                insert into answer_item (id, answer_key_id, item_key, dimension, expected_value,
                                         guide_section, enabled)
                values (?, ?, ?, ?, ?::jsonb, ?, ?)
                """, item.id(), item.answerKeyId(), item.itemKey(), item.dimension(),
                item.expectedValue(), item.guideSection(), item.enabled());
    }

    public List<AnswerItemRow> answerItems(UUID answerKeyId) {
        return jdbc.query("select * from answer_item where answer_key_id = ? order by item_key",
                (rs, i) -> new AnswerItemRow(
                        rs.getObject("id", UUID.class), rs.getObject("answer_key_id", UUID.class),
                        rs.getString("item_key"), rs.getString("dimension"),
                        rs.getString("expected_value"), rs.getString("guide_section"),
                        rs.getBoolean("enabled")),
                answerKeyId);
    }

    public void publishAnswerKey(UUID answerKeyId) {
        jdbc.update("update answer_key_version set state = 'PUBLISHED' where id = ?", answerKeyId);
    }

    // ------------------------------------------------------------ 试标

    public Optional<AttemptRow> findAttempt(UUID activityId, UUID learnerId) {
        return jdbc.query("select * from training_attempt where activity_id = ? and learner_id = ?",
                (rs, i) -> new AttemptRow(
                        rs.getObject("id", UUID.class), rs.getObject("activity_id", UUID.class),
                        rs.getObject("learner_id", UUID.class), rs.getString("payload"),
                        rs.getLong("revision"), rs.getString("state"),
                        rs.getTimestamp("updated_at").toInstant()),
                activityId, learnerId).stream().findFirst();
    }

    public Optional<AttemptRow> findAttemptById(UUID attemptId) {
        return jdbc.query("select * from training_attempt where id = ?",
                (rs, i) -> new AttemptRow(
                        rs.getObject("id", UUID.class), rs.getObject("activity_id", UUID.class),
                        rs.getObject("learner_id", UUID.class), rs.getString("payload"),
                        rs.getLong("revision"), rs.getString("state"),
                        rs.getTimestamp("updated_at").toInstant()),
                attemptId).stream().findFirst();
    }

    public Optional<AttemptRow> lockAttempt(UUID activityId, UUID learnerId) {
        return jdbc.query("select * from training_attempt where activity_id = ? and learner_id = ? "
                        + "for update",
                (rs, i) -> new AttemptRow(
                        rs.getObject("id", UUID.class), rs.getObject("activity_id", UUID.class),
                        rs.getObject("learner_id", UUID.class), rs.getString("payload"),
                        rs.getLong("revision"), rs.getString("state"),
                        rs.getTimestamp("updated_at").toInstant()),
                activityId, learnerId).stream().findFirst();
    }

    public void insertAttempt(UUID id, UUID activityId, UUID learnerId, String payload) {
        jdbc.update("insert into training_attempt (id, activity_id, learner_id, payload, revision, state) "
                + "values (?, ?, ?, ?::jsonb, 1, 'DRAFT')", id, activityId, learnerId, payload);
    }

    public void updateAttempt(UUID id, String payload) {
        jdbc.update("update training_attempt set payload = ?::jsonb, revision = revision + 1, "
                + "updated_at = now() where id = ?", payload, id);
    }

    public void markAttemptSubmitted(UUID id) {
        jdbc.update("update training_attempt set state = 'SUBMITTED', revision = revision + 1, "
                + "updated_at = now() where id = ?", id);
    }

    public void insertSnapshot(UUID id, UUID attemptId, UUID answerKeyId, String payload, String hash) {
        jdbc.update("insert into training_snapshot (id, attempt_id, answer_key_id, payload, content_hash) "
                + "values (?, ?, ?, ?::jsonb, ?)", id, attemptId, answerKeyId, payload, hash);
    }

    public List<SnapshotRow> snapshotsForAttempt(UUID attemptId) {
        return jdbc.query("select * from training_snapshot where attempt_id = ? order by submitted_at desc",
                (rs, i) -> new SnapshotRow(
                        rs.getObject("id", UUID.class), rs.getObject("attempt_id", UUID.class),
                        rs.getObject("answer_key_id", UUID.class), rs.getString("payload"),
                        rs.getString("content_hash"), rs.getTimestamp("submitted_at").toInstant()),
                attemptId);
    }

    public Optional<SnapshotRow> findSnapshot(UUID id) {
        return jdbc.query("select * from training_snapshot where id = ?",
                (rs, i) -> new SnapshotRow(
                        rs.getObject("id", UUID.class), rs.getObject("attempt_id", UUID.class),
                        rs.getObject("answer_key_id", UUID.class), rs.getString("payload"),
                        rs.getString("content_hash"), rs.getTimestamp("submitted_at").toInstant()),
                id).stream().findFirst();
    }

    public void insertFeedback(UUID id, UUID snapshotId, UUID itemId, String actualValue,
                               Boolean correct, String difference, String guideRef) {
        jdbc.update("""
                insert into training_feedback (id, training_snapshot_id, answer_item_id, actual_value,
                                               is_correct, difference, guide_ref)
                values (?, ?, ?, ?::jsonb, ?, ?, ?)
                """, id, snapshotId, itemId, actualValue, correct, difference, guideRef);
    }

    public List<FeedbackRow> feedback(UUID snapshotId) {
        return jdbc.query("select * from training_feedback where training_snapshot_id = ?",
                (rs, i) -> new FeedbackRow(
                        rs.getObject("id", UUID.class), rs.getObject("training_snapshot_id", UUID.class),
                        rs.getObject("answer_item_id", UUID.class), rs.getString("actual_value"),
                        (Boolean) rs.getObject("is_correct"), rs.getString("difference"),
                        rs.getString("guide_ref")),
                snapshotId);
    }

    public int countAttempts(UUID activityId, String state) {
        Integer n = jdbc.queryForObject("select count(*) from training_attempt where activity_id = ? "
                + "and state = ?", Integer.class, activityId, state);
        return n == null ? 0 : n;
    }

    public void insertNote(UUID id, UUID activityId, String sourceFeedbackIds, String kind, String content,
                           UUID createdBy) {
        jdbc.update("insert into teaching_note (id, activity_id, source_feedback_ids, note_kind, content, "
                        + "created_by) values (?, ?, ?::jsonb, ?, ?, ?)",
                id, activityId, sourceFeedbackIds, kind, content, createdBy);
    }

    public List<java.util.Map<String, Object>> notes(UUID activityId) {
        return jdbc.queryForList("select id, note_kind, content, created_by, created_at from teaching_note "
                + "where activity_id = ? order by created_at", activityId);
    }

    public static String asJson(Object value) {
        return Json.write(value);
    }
}
