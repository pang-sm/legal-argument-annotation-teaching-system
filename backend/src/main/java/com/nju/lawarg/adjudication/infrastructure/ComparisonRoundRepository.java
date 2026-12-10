package com.nju.lawarg.adjudication.infrastructure;

import com.nju.lawarg.common.port.TaskContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class ComparisonRoundRepository {
    public record Round(UUID id, long revision, String state, UUID segVersionId, UUID guideVersionId,
                        UUID baseFinalSnapshotId) {}
    public record Candidate(UUID ownerId, String ownerName, String authorState,
                            UUID snapshotId, Instant submittedAt) {}
    public record Member(UUID ownerId, String ownerName, UUID snapshotId, String authorState, boolean valid) {}
    public record HistoricalSubmission(UUID snapshotId, UUID ownerId, String ownerName, Instant submittedAt,
                                       UUID segVersionId, boolean valid) {}

    private static final RowMapper<Round> ROUND = (row, n) -> new Round(
            row.getObject("id", UUID.class), row.getLong("revision_no"), row.getString("state"),
            row.getObject("seg_version_id", UUID.class), row.getObject("guide_version_id", UUID.class),
            row.getObject("base_final_snapshot_id", UUID.class));

    private final JdbcTemplate jdbc;

    public ComparisonRoundRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Round current(UUID taskId) {
        return jdbc.query("""
                select * from comparison_round where task_id = ? and state = 'FROZEN'
                """, ROUND, taskId).stream().findFirst().orElse(null);
    }

    public List<Round> previous(UUID taskId) {
        return jdbc.query("""
                select * from comparison_round where task_id = ? and state = 'SUPERSEDED' order by revision_no desc
                """, ROUND, taskId);
    }

    /** Only the latest valid submission for each currently eligible annotator is selectable. */
    public List<Candidate> candidates(TaskContext task) {
        return jdbc.query("""
                select u.id, u.display_name, p.id as snapshot_id, p.submitted_at,
                    case when u.status <> 'ACTIVE' then 'DISABLED'
                         when g.id is null then 'ROLE_REVOKED' else 'ELIGIBLE' end as author_state
                from task_member m
                join user_account u on u.id = m.user_id
                left join role_grant g on g.user_id = u.id and g.role_code = 'ANNOTATOR' and g.revoked_at is null
                left join lateral (
                    select s.id, s.submitted_at from annotation_snapshot s
                    where s.task_id = m.task_id and s.owner_id = m.user_id
                        and s.seg_version_id = ? and s.guide_version_id = ? and s.source_kind = 'PERSONAL'
                        and coalesce((select v.state from version_validity v
                            where v.object_kind = 'ANNOTATION_SNAPSHOT' and v.object_id = s.id
                            order by v.event_order desc limit 1), 'VALID') = 'VALID'
                    order by s.submission_order desc limit 1
                ) p on g.id is not null and u.status = 'ACTIVE'
                where m.task_id = ? and m.member_kind = 'ANNOTATOR' and m.ended_at is null
                order by m.assigned_at, m.user_id
                """, (row, n) -> new Candidate(row.getObject("id", UUID.class), row.getString("display_name"),
                row.getString("author_state"), row.getObject("snapshot_id", UUID.class),
                row.getTimestamp("submitted_at") == null ? null : row.getTimestamp("submitted_at").toInstant()),
                task.activeSegId(), task.guideVersionId(), task.taskId());
    }

    /**
     * Stabilize the eligibility reads with account/role row locks. The task lock
     * already serializes membership changes and same-task submission.
     */
    public void lockAuthorEligibility(UUID taskId) {
        jdbc.queryForList("""
                select u.id from task_member m join user_account u on u.id = m.user_id
                where m.task_id = ? and m.ended_at is null and m.member_kind in ('ANNOTATOR', 'ADJUDICATOR')
                order by u.id for share of u
                """, UUID.class, taskId);
        jdbc.queryForList("""
                select g.id from task_member m join role_grant g on g.user_id = m.user_id
                where m.task_id = ? and m.ended_at is null and m.member_kind in ('ANNOTATOR', 'ADJUDICATOR')
                    and g.revoked_at is null and g.role_code = m.member_kind
                order by g.id for share of g
                """, UUID.class, taskId);
    }

    public List<Member> members(UUID roundId) {
        return jdbc.query("""
                select m.owner_id, u.display_name, m.snapshot_id,
                    case when u.status <> 'ACTIVE' then 'DISABLED'
                         when not exists (select 1 from task_member t where t.task_id = m.task_id
                            and t.user_id = m.owner_id and t.member_kind = 'ANNOTATOR' and t.ended_at is null)
                         then 'EXITED'
                         when not exists (select 1 from role_grant g where g.user_id = m.owner_id
                            and g.role_code = 'ANNOTATOR' and g.revoked_at is null)
                         then 'ROLE_REVOKED' else 'ELIGIBLE' end as author_state,
                    coalesce((select v.state from version_validity v where v.object_kind = 'ANNOTATION_SNAPSHOT'
                        and v.object_id = m.snapshot_id order by v.event_order desc limit 1), 'VALID') = 'VALID' as valid
                from comparison_round_member m join user_account u on u.id = m.owner_id
                join annotation_snapshot s on s.id = m.snapshot_id
                where m.round_id = ? order by s.submission_order
                """, (row, n) -> new Member(row.getObject("owner_id", UUID.class),
                row.getString("display_name"), row.getObject("snapshot_id", UUID.class),
                row.getString("author_state"), row.getBoolean("valid")), roundId);
    }

    public List<HistoricalSubmission> history(UUID taskId, UUID roundId) {
        return jdbc.query("""
                select s.id, s.owner_id, u.display_name, s.submitted_at, s.seg_version_id,
                    coalesce((select v.state from version_validity v where v.object_kind = 'ANNOTATION_SNAPSHOT'
                        and v.object_id = s.id order by v.event_order desc limit 1), 'VALID') = 'VALID' as valid
                from annotation_snapshot s join user_account u on u.id = s.owner_id
                where s.task_id = ? and s.source_kind = 'PERSONAL'
                    and not exists (select 1 from comparison_round_member m where m.round_id = ? and m.snapshot_id = s.id)
                order by s.submission_order desc
                """, (row, n) -> new HistoricalSubmission(row.getObject("id", UUID.class),
                row.getObject("owner_id", UUID.class), row.getString("display_name"),
                row.getTimestamp("submitted_at").toInstant(), row.getObject("seg_version_id", UUID.class),
                row.getBoolean("valid")), taskId, roundId);
    }

    public int newerSubmissionCount(UUID roundId) {
        Integer count = jdbc.queryForObject("""
                select count(*) from comparison_round r
                join annotation_snapshot s on s.task_id = r.task_id and s.seg_version_id = r.seg_version_id
                    and s.guide_version_id = r.guide_version_id and s.source_kind = 'PERSONAL'
                where r.id = ? and s.submission_order > r.submission_ceiling
                    and coalesce((select v.state from version_validity v where v.object_kind = 'ANNOTATION_SNAPSHOT'
                        and v.object_id = s.id order by v.event_order desc limit 1), 'VALID') = 'VALID'
                """, Integer.class, roundId);
        return count == null ? 0 : count;
    }

    public Round freeze(TaskContext task, UUID actor, UUID baseFinal, List<Candidate> selected) {
        UUID id = UUID.randomUUID();
        jdbc.update("update comparison_round set state = 'SUPERSEDED' where task_id = ? and state = 'FROZEN'",
                task.taskId());
        jdbc.update("""
                insert into comparison_round (id, task_id, seg_version_id, guide_version_id, revision_no,
                    submission_ceiling, state, base_final_snapshot_id, created_by)
                select ?, ?, ?, ?, coalesce(max(revision_no), 0) + 1,
                    coalesce((select max(submission_order) from annotation_snapshot where task_id = ?), 0),
                    'BUILDING', ?, ?
                from comparison_round where task_id = ?
                """, id, task.taskId(), task.activeSegId(), task.guideVersionId(),
                task.taskId(), baseFinal, actor, task.taskId());
        for (var candidate : selected) {
            jdbc.update("""
                    insert into comparison_round_member (round_id, task_id, seg_version_id, guide_version_id,
                        owner_id, snapshot_id) values (?, ?, ?, ?, ?, ?)
                    """, id, task.taskId(), task.activeSegId(), task.guideVersionId(),
                    candidate.ownerId(), candidate.snapshotId());
        }
        jdbc.update("update comparison_round set state = 'FROZEN' where id = ?", id);
        return current(task.taskId());
    }

    public void bindFinal(TaskContext task, UUID finalId, UUID roundId) {
        jdbc.update("""
                insert into comparison_round_final (final_snapshot_id, round_id, task_id, seg_version_id, guide_version_id)
                values (?, ?, ?, ?, ?)
                """, finalId, roundId, task.taskId(), task.activeSegId(), task.guideVersionId());
    }

    public boolean hasInvalidFinalDependencies(UUID finalId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select final_has_invalid_comparison_dependencies(?)",
                Boolean.class, finalId));
    }

    public void advanceTaskRevision(UUID taskId) {
        jdbc.update("update annotation_task set revision = revision + 1, updated_at = now() where id = ?", taskId);
    }
}
