package com.nju.lawarg.teaching.infrastructure;

import com.nju.lawarg.common.Json;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TeachingRepository {

    public record ActivityRow(UUID id, String name, UUID teacherId, UUID scopeId, UUID guideVersionId,
                              UUID answerKeyId, String state, long revision, String segmentPlan,
                              Instant createdAt, UUID demoTaskId, UUID demoFinalSnapshotId, UUID standardSegVersionId) {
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
                             String state, int attemptNo) {
    }

    public record SnapshotRow(UUID id, UUID attemptId, UUID answerKeyId, Integer answerVersion, String payload,
                              String contentHash, Instant submittedAt) {
    }

    public record FeedbackRow(UUID feedbackId, String itemKey, String dimension, String expectedValue, String actualValue,
                              Boolean isCorrect, String difference, String guideRef) {
    }

    public record LearnerSubmission(UUID learnerId, boolean active, boolean submitted, SnapshotRow snapshot) {
    }

    public record SubmissionHistory(UUID snapshotId, int attemptNo, Instant submittedAt, Integer answerVersion) {
    }

    public record NoteRow(UUID id, UUID issueId, int version, UUID previousRevisionId, String noteKind,
                          String content, List<String> sourceFeedbackIds, UUID createdBy, Instant createdAt,
                          UUID revisedBy, Instant revisedAt, boolean current) {
    }

    private static final RowMapper<ActivityRow> ACTIVITY_MAPPER = (rs, i) -> new ActivityRow(
            rs.getObject("id", UUID.class), rs.getString("name"),
            rs.getObject("teacher_id", UUID.class), rs.getObject("scope_id", UUID.class),
            rs.getObject("guide_version_id", UUID.class), rs.getObject("answer_key_id", UUID.class),
            rs.getString("state"), rs.getLong("revision"), rs.getString("segment_plan"),
            rs.getTimestamp("created_at").toInstant(), rs.getObject("demo_task_id", UUID.class),
            rs.getObject("demo_final_snapshot_id", UUID.class), rs.getObject("standard_seg_version_id", UUID.class));

    private final JdbcTemplate jdbc;

    public TeachingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------ 活动

    public void insertActivity(ActivityRow row) {
        jdbc.update("""
                insert into teaching_activity (id, name, teacher_id, scope_id, guide_version_id,
                                               state, revision, segment_plan, demo_task_id, demo_final_snapshot_id,
                                               standard_seg_version_id)
                values (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)
                """, row.id(), row.name(), row.teacherId(), row.scopeId(), row.guideVersionId(),
                row.state(), row.revision(), row.segmentPlan(), row.demoTaskId(), row.demoFinalSnapshotId(),
                row.standardSegVersionId());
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

    public Optional<ActivityRow> lockActivityForAttempt(UUID id) {
        return jdbc.query("select * from teaching_activity where id = ? for share", ACTIVITY_MAPPER, id)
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

    public void bumpActivityRevision(UUID activityId) {
        jdbc.update("update teaching_activity set revision = revision + 1, updated_at = now() where id = ?", activityId);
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

    private static final RowMapper<AnswerKeyRow> ANSWER_KEY_MAPPER = (rs, i) -> new AnswerKeyRow(
            rs.getObject("id", UUID.class), rs.getObject("activity_id", UUID.class),
            rs.getInt("version_no"), rs.getObject("guide_version_id", UUID.class),
            rs.getString("state"), rs.getObject("confirmed_by", UUID.class),
            rs.getTimestamp("created_at").toInstant());

    public Optional<AnswerKeyRow> findAnswerKey(UUID id) {
        return jdbc.query("select * from answer_key_version where id = ?",
                ANSWER_KEY_MAPPER, id).stream().findFirst();
    }

    /** Serialize publication with the V6 draft-item trigger's shared version lock. */
    public Optional<AnswerKeyRow> lockAnswerKey(UUID id, UUID activityId) {
        return jdbc.query("select * from answer_key_version where id = ? and activity_id = ? for update",
                ANSWER_KEY_MAPPER, id, activityId).stream().findFirst();
    }

    public List<AnswerKeyRow> answerKeys(UUID activityId, Integer version, String state, long offset, int limit) {
        return jdbc.query("""
                select * from answer_key_version where activity_id = ?
                    and (?::integer is null or version_no = ?) and (?::text is null or state = ?)
                order by version_no desc limit ? offset ?
                """, ANSWER_KEY_MAPPER, activityId, version, version, state, state, limit, offset);
    }

    public long countAnswerKeys(UUID activityId, Integer version, String state) {
        return jdbc.queryForObject("""
                select count(*) from answer_key_version where activity_id = ?
                    and (?::integer is null or version_no = ?) and (?::text is null or state = ?)
                """, Long.class, activityId, version, version, state, state);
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
        jdbc.update("update answer_key_version set state = 'PUBLISHED' where id = ? and state <> 'PUBLISHED'", answerKeyId);
    }

    // ------------------------------------------------------------ 试标

    private static final RowMapper<AttemptRow> ATTEMPT_MAPPER = (rs, i) -> new AttemptRow(
            rs.getObject("id", UUID.class), rs.getObject("activity_id", UUID.class),
            rs.getObject("learner_id", UUID.class), rs.getString("payload"), rs.getLong("revision"),
            rs.getString("state"), rs.getInt("attempt_no"));

    private static final String LATEST_ATTEMPT = """
            select * from training_attempt where activity_id = ? and learner_id = ?
            order by attempt_no desc limit 1
            """;

    public Optional<AttemptRow> findAttempt(UUID activityId, UUID learnerId) {
        return jdbc.query(LATEST_ATTEMPT, ATTEMPT_MAPPER, activityId, learnerId).stream().findFirst();
    }

    public Optional<AttemptRow> findAttemptById(UUID attemptId) {
        return jdbc.query("select * from training_attempt where id = ?", ATTEMPT_MAPPER, attemptId)
                .stream().findFirst();
    }

    public Optional<AttemptRow> lockAttempt(UUID activityId, UUID learnerId) {
        return jdbc.query(LATEST_ATTEMPT + " for update", ATTEMPT_MAPPER, activityId, learnerId).stream().findFirst();
    }

    public void insertAttempt(UUID id, UUID activityId, UUID learnerId, String payload, long revision, int attemptNo) {
        jdbc.update("""
                insert into training_attempt (id, activity_id, learner_id, payload, revision, attempt_no, state)
                values (?, ?, ?, ?::jsonb, ?, ?, 'DRAFT')
                """, id, activityId, learnerId, payload, revision, attemptNo);
    }

    public List<SubmissionHistory> submissionHistory(UUID activityId, UUID learnerId) {
        return jdbc.query("""
                select s.id, a.attempt_no, s.submitted_at, k.version_no
                from training_attempt a join training_snapshot s on s.attempt_id = a.id
                left join answer_key_version k on k.id = s.answer_key_id
                where a.activity_id = ? and a.learner_id = ?
                order by a.attempt_no desc, s.submitted_at desc, s.id
                """, (rs, i) -> new SubmissionHistory(rs.getObject("id", UUID.class), rs.getInt("attempt_no"),
                rs.getTimestamp("submitted_at").toInstant(), rs.getObject("version_no", Integer.class)),
                activityId, learnerId);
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

    private static final String SNAPSHOT_SELECT = """
            select s.*, k.version_no from training_snapshot s
            left join answer_key_version k on k.id = s.answer_key_id
            """;
    private static final RowMapper<SnapshotRow> SNAPSHOT_MAPPER = (rs, i) -> new SnapshotRow(
            rs.getObject("id", UUID.class), rs.getObject("attempt_id", UUID.class),
            rs.getObject("answer_key_id", UUID.class), rs.getObject("version_no", Integer.class),
            rs.getString("payload"), rs.getString("content_hash"), rs.getTimestamp("submitted_at").toInstant());

    public Optional<SnapshotRow> latestSnapshot(UUID attemptId) {
        return jdbc.query(SNAPSHOT_SELECT + " where s.attempt_id = ? order by s.submitted_at desc, s.id limit 1",
                SNAPSHOT_MAPPER, attemptId).stream().findFirst();
    }

    public Optional<SnapshotRow> findSnapshot(UUID id) {
        return jdbc.query(SNAPSHOT_SELECT + " where s.id = ?", SNAPSHOT_MAPPER, id).stream().findFirst();
    }

    public void insertFeedback(UUID id, UUID snapshotId, UUID itemId, String actualValue,
                               Boolean correct, String difference, String guideRef) {
        jdbc.update("""
                insert into training_feedback (id, training_snapshot_id, answer_item_id, actual_value,
                                               is_correct, difference, guide_ref)
                values (?, ?, ?, ?::jsonb, ?, ?, ?)
                """, id, snapshotId, itemId, actualValue, correct, difference, guideRef);
    }

    private static final String FEEDBACK_SELECT = """
            select s.id as snapshot_id, f.id as feedback_id, i.item_key, i.dimension, i.expected_value, f.actual_value,
                   f.is_correct, f.difference, coalesce(f.guide_ref, i.guide_section) as guide_ref
            from training_snapshot s
            join answer_item i on i.answer_key_id = s.answer_key_id and i.enabled
            left join training_feedback f on f.training_snapshot_id = s.id and f.answer_item_id = i.id
            """;
    private static final RowMapper<FeedbackRow> FEEDBACK_MAPPER = (rs, i) -> new FeedbackRow(
            rs.getObject("feedback_id", UUID.class), rs.getString("item_key"), rs.getString("dimension"), rs.getString("expected_value"),
            rs.getString("actual_value"), (Boolean) rs.getObject("is_correct"),
            rs.getString("difference"), rs.getString("guide_ref"));

    public List<FeedbackRow> feedback(UUID snapshotId) {
        return jdbc.query(FEEDBACK_SELECT + " where s.id = ? order by i.item_key", FEEDBACK_MAPPER, snapshotId);
    }

    public Map<UUID, List<FeedbackRow>> activityFeedback(UUID activityId) {
        return jdbc.query(FEEDBACK_SELECT + """
                join training_attempt a on a.id = s.attempt_id
                where a.activity_id = ? order by s.id, i.item_key
                """, rs -> {
            Map<UUID, List<FeedbackRow>> rows = new HashMap<>();
            while (rs.next()) {
                rows.computeIfAbsent(rs.getObject("snapshot_id", UUID.class), k -> new ArrayList<>())
                        .add(FEEDBACK_MAPPER.mapRow(rs, rs.getRow()));
            }
            return rows;
        }, activityId);
    }

    public List<LearnerSubmission> learnerSubmissions(UUID activityId) {
        return jdbc.query("""
                with roster as (
                    select learner_id, bool_or(ended_at is null) as active, min(joined_at) as first_join
                    from activity_member where activity_id = ? group by learner_id
                )
                select roster.learner_id, roster.active, s.*, k.version_no from roster
                left join lateral (
                    select snap.* from training_attempt a join training_snapshot snap on snap.attempt_id = a.id
                    where a.activity_id = ? and a.learner_id = roster.learner_id and a.state = 'SUBMITTED'
                    order by a.attempt_no desc, snap.submitted_at desc, snap.id limit 1
                ) s on true
                left join answer_key_version k on k.id = s.answer_key_id
                where roster.active or s.id is not null order by roster.first_join, roster.learner_id
                """, (rs, i) -> new LearnerSubmission(rs.getObject("learner_id", UUID.class),
                rs.getBoolean("active"), rs.getObject("id") != null,
                rs.getObject("id") == null ? null : SNAPSHOT_MAPPER.mapRow(rs, i)), activityId, activityId);
    }

    public int countAttempts(UUID activityId, String state) {
        Integer n = jdbc.queryForObject("""
                select count(distinct a.learner_id) from training_attempt a where a.activity_id = ? and a.state = ?
                  and exists(select 1 from activity_member m where m.activity_id = a.activity_id
                             and m.learner_id = a.learner_id)
                """, Integer.class, activityId, state);
        return n == null ? 0 : n;
    }

    public int countFeedbackSources(UUID activityId, String sourceIds) {
        return jdbc.queryForObject("""
                select count(*) from training_feedback f
                join training_snapshot s on s.id = f.training_snapshot_id
                join training_attempt a on a.id = s.attempt_id
                where a.activity_id = ?
                  and f.id in (select value::uuid from jsonb_array_elements_text(?::jsonb))
                """, Integer.class, activityId, sourceIds);
    }

    public void insertNote(UUID activityId, NoteRow row) {
        jdbc.update("""
                insert into teaching_note (id, activity_id, source_feedback_ids, note_kind, content, created_by,
                    created_at, issue_id, version_no, previous_revision_id, revised_by, revised_at)
                values (?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, row.id(), activityId, Json.write(row.sourceFeedbackIds()), row.noteKind(), row.content(),
                row.createdBy(), java.sql.Timestamp.from(row.createdAt()), row.issueId(), row.version(),
                row.previousRevisionId(), row.revisedBy(), java.sql.Timestamp.from(row.revisedAt()));
    }

    private static final RowMapper<NoteRow> NOTE_MAPPER = (rs, i) -> new NoteRow(
            rs.getObject("id", UUID.class), rs.getObject("issue_id", UUID.class), rs.getInt("version_no"),
            rs.getObject("previous_revision_id", UUID.class), rs.getString("note_kind"), rs.getString("content"),
            Json.readList(rs.getString("source_feedback_ids"), String.class), rs.getObject("created_by", UUID.class),
            rs.getTimestamp("created_at").toInstant(), rs.getObject("revised_by", UUID.class),
            rs.getTimestamp("revised_at").toInstant(), rs.getBoolean("is_current"));

    public List<NoteRow> notes(UUID activityId, String kind, long offset, int pageSize) {
        return jdbc.query("""
                select * from (
                    select distinct on (issue_id) *, true as is_current from teaching_note
                    where activity_id = ? and (?::text is null or note_kind = ?)
                    order by issue_id, version_no desc
                ) current_notes order by revised_at desc, id limit ? offset ?
                """, NOTE_MAPPER, activityId, kind, kind, pageSize, offset);
    }

    public long countNotes(UUID activityId, String kind) {
        return jdbc.queryForObject("""
                select count(distinct issue_id) from teaching_note
                where activity_id = ? and (?::text is null or note_kind = ?)
                """, Long.class, activityId, kind, kind);
    }

    public List<NoteRow> noteVersions(UUID activityId, UUID issueId) {
        return jdbc.query("""
                select *, row_number() over (order by version_no desc) = 1 as is_current
                from teaching_note where activity_id = ? and issue_id = ? order by version_no desc
                """, NOTE_MAPPER, activityId, issueId);
    }

    public static String asJson(Object value) {
        return Json.write(value);
    }
}
