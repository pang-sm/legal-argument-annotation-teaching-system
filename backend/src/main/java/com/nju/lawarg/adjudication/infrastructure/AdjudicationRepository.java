package com.nju.lawarg.adjudication.infrastructure;

import com.nju.lawarg.adjudication.domain.AdjudicationDecision;
import com.nju.lawarg.adjudication.domain.ReviewIssue;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class AdjudicationRepository {

    public record DraftRow(UUID id, UUID taskId, UUID segVersionId, UUID guideVersionId,
                           String payload, long revision, boolean graphConfirmed, UUID comparisonRoundId) {
    }

    private static final RowMapper<AdjudicationDecision> DECISION_MAPPER = (rs, i) -> new AdjudicationDecision(
            rs.getObject("id", UUID.class),
            rs.getObject("task_id", UUID.class),
            rs.getObject("seg_version_id", UUID.class),
            rs.getString("target_kind"),
            rs.getString("target_key"),
            rs.getObject("source_snapshot_id", UUID.class),
            rs.getString("source_item_id"),
            rs.getString("decided_value"),
            rs.getString("action"),
            rs.getString("reason"),
            rs.getObject("decided_by", UUID.class),
            rs.getObject("previous_decision_id", UUID.class),
            rs.getTimestamp("created_at").toInstant(),
            rs.getObject("comparison_round_id", UUID.class));

    private static final RowMapper<ReviewIssue> REVIEW_MAPPER = (rs, i) -> new ReviewIssue(
            rs.getObject("id", UUID.class),
            rs.getObject("task_id", UUID.class),
            rs.getString("object_ref"),
            rs.getString("question"),
            rs.getString("state"),
            rs.getString("opinion"),
            rs.getString("confirmed_person"),
            rs.getString("evidence"),
            rs.getObject("recorded_by", UUID.class),
            rs.getTimestamp("resolved_at") == null ? null : rs.getTimestamp("resolved_at").toInstant(),
            rs.getTimestamp("created_at").toInstant(), rs.getLong("revision"),
            rs.getObject("seg_version_id", UUID.class), rs.getBoolean("historical"));

    private final JdbcTemplate jdbc;

    public AdjudicationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------ 决定

    public void insertDecision(AdjudicationDecision d) {
        jdbc.update("""
                insert into adjudication_decision (id, task_id, seg_version_id, target_kind, target_key,
                        source_snapshot_id, source_item_id, decided_value, action, reason, decided_by,
                        previous_decision_id, comparison_round_id)
                values (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?)
                """, d.id(), d.taskId(), d.segVersionId(), d.targetKind(), d.targetKey(),
                d.sourceSnapshotId(), d.sourceItemId(), d.decidedValue(), d.action(), d.reason(),
                d.decidedBy(), d.previousDecisionId(), d.comparisonRoundId());
    }

    public Optional<AdjudicationDecision> findDecision(UUID id) {
        return jdbc.query("select * from adjudication_decision where id = ?", DECISION_MAPPER, id)
                .stream().findFirst();
    }

    public List<AdjudicationDecision> decisions(UUID taskId) {
        return jdbc.query("select * from adjudication_decision where task_id = ? order by decision_order",
                DECISION_MAPPER, taskId);
    }

    public void insertFinalMapping(UUID finalSnapshotId, UUID decisionId) {
        jdbc.update("insert into final_snapshot_decision (final_snapshot_id, decision_id) values (?, ?) "
                + "on conflict do nothing", finalSnapshotId, decisionId);
    }

    /** Freeze the reviewed task issues and the decision log boundary under the task lock. */
    public void recordFinalization(UUID taskId, UUID snapshotId, UUID actorId, UUID segmentVersion,
                                   UUID currentFinalId, UUID comparisonRoundId) {
        jdbc.update("""
                insert into finalization_evidence
                    (snapshot_id, task_id, finalized_by, last_decision_order, previous_snapshot_id, reviews)
                select ?, ?, ?, coalesce((select max(decision_order) from adjudication_decision
                           where task_id = ? and seg_version_id = ?
                             and comparison_round_id is not distinct from ?::uuid), 0),
                    coalesce(?::uuid, (select s.id from annotation_snapshot s
                        join version_validity v on v.object_id = s.id and v.object_kind = 'ANNOTATION_SNAPSHOT'
                        where s.task_id = ? and s.owner_id is null and s.source_kind in ('FINAL', 'DEMO')
                          and v.state = 'VALID'
                        order by v.event_order desc limit 1)),
                    coalesce((select jsonb_agg(jsonb_build_object(
                        'id', r.id, 'objectRef', r.object_ref, 'question', r.question, 'state', r.state,
                        'opinion', r.opinion, 'confirmedPerson', r.confirmed_person, 'evidence', r.evidence,
                        'recordedBy', r.recorded_by, 'resolvedAt', r.resolved_at)
                        order by r.created_at, r.id) from review_issue r
                        where r.task_id = ? and r.seg_version_id = ? and r.state = 'RESOLVED'), '[]'::jsonb)
                """, snapshotId, taskId, actorId, taskId, segmentVersion, comparisonRoundId,
                currentFinalId, taskId, taskId, segmentVersion);
    }

    // ------------------------------------------------------------ 裁定草稿

    public Optional<DraftRow> draft(UUID taskId) {
        return jdbc.query("select * from adjudication_draft where task_id = ?",
                        (rs, i) -> new DraftRow(
                                rs.getObject("id", UUID.class),
                                rs.getObject("task_id", UUID.class),
                                rs.getObject("seg_version_id", UUID.class),
                                rs.getObject("guide_version_id", UUID.class),
                                rs.getString("payload"),
                                rs.getLong("revision"),
                                rs.getBoolean("graph_confirmed"),
                                rs.getObject("comparison_round_id", UUID.class)),
                        taskId)
                .stream().findFirst();
    }

    public void upsertDraft(UUID taskId, UUID segVersionId, UUID guideVersionId, String payload,
                            boolean graphConfirmed, UUID comparisonRoundId) {
        Optional<DraftRow> existing = draft(taskId);
        if (existing.isEmpty()) {
            jdbc.update("""
                    insert into adjudication_draft (id, task_id, seg_version_id, guide_version_id, payload,
                                                    revision, graph_confirmed, comparison_round_id)
                    values (?, ?, ?, ?, ?::jsonb, 1, ?, ?)
                    """, UUID.randomUUID(), taskId, segVersionId, guideVersionId, payload, graphConfirmed, comparisonRoundId);
        } else {
            jdbc.update("""
                    update adjudication_draft set seg_version_id = ?, guide_version_id = ?, payload = ?::jsonb,
                           revision = revision + 1, graph_confirmed = ?, comparison_round_id = ?, updated_at = now()
                    where task_id = ?
                    """, segVersionId, guideVersionId, payload, graphConfirmed, comparisonRoundId, taskId);
        }
    }

    public void setGraphConfirmed(UUID taskId, boolean confirmed) {
        jdbc.update("update adjudication_draft set graph_confirmed = ?, revision = revision + 1, "
                + "updated_at = now() where task_id = ?", confirmed, taskId);
    }

    // ------------------------------------------------------------ 复核

    public void insertReview(ReviewIssue issue) {
        jdbc.update("""
                insert into review_issue (id, task_id, object_ref, question, state, opinion,
                        confirmed_person, evidence, recorded_by, resolved_at, seg_version_id)
                values (?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?)
                """, issue.id(), issue.taskId(), issue.objectRef(), issue.question(), issue.state(),
                issue.opinion(), issue.confirmedPerson(), issue.evidence(), issue.recordedBy(),
                issue.resolvedAt() == null ? null : java.sql.Timestamp.from(issue.resolvedAt()), issue.segVersionId());
    }

    public Optional<ReviewIssue> findReview(UUID id) {
        return jdbc.query("""
                select r.*, r.seg_version_id is null or r.seg_version_id is distinct from t.active_seg_id as historical
                from review_issue r join annotation_task t on t.id = r.task_id where r.id = ?
                """, REVIEW_MAPPER, id).stream().findFirst();
    }

    public List<ReviewIssue> reviews(UUID taskId) {
        return jdbc.query("""
                select r.*, r.seg_version_id is null or r.seg_version_id is distinct from t.active_seg_id as historical
                from review_issue r join annotation_task t on t.id = r.task_id
                where r.task_id = ? order by r.created_at, r.id
                """, REVIEW_MAPPER, taskId);
    }

    public com.nju.lawarg.common.PageView<ReviewIssue> reviewPage(UUID taskId, String state, UUID segVersionId,
                                                               com.nju.lawarg.common.PageRequest page) {
        String from = """
                from review_issue r join annotation_task t on t.id = r.task_id
                where r.task_id = ? and r.state = coalesce(?, r.state)
                  and (?::uuid is null or r.seg_version_id = ?)
                """;
        long total = jdbc.queryForObject("select count(*) " + from, Long.class, taskId, state, segVersionId, segVersionId);
        List<ReviewIssue> items = jdbc.query(
                "select r.*, r.seg_version_id is null or r.seg_version_id is distinct from t.active_seg_id as historical "
                        + from + " order by r.created_at, r.id limit ? offset ?",
                REVIEW_MAPPER, taskId, state, segVersionId, segVersionId, page.pageSize(), page.offset());
        return com.nju.lawarg.common.PageView.of(page, items, total);
    }

    public void resolveReview(UUID id, String opinion, String confirmedPerson, String evidence) {
        jdbc.update("""
                update review_issue set state = 'RESOLVED', opinion = ?, confirmed_person = ?, revision = revision + 1,
                       evidence = ?, resolved_at = now()
                where id = ? and state = 'PENDING'
                """, opinion, confirmedPerson, evidence, id);
    }

    public int pendingReviews(UUID taskId) {
        return currentReviewCount(taskId, "PENDING");
    }

    public int currentReviewCount(UUID taskId, String state) {
        Integer n = jdbc.queryForObject("""
                select count(*) from review_issue r join annotation_task t on t.id = r.task_id
                    and t.active_seg_id = r.seg_version_id
                where r.task_id = ? and r.state = ?
                """, Integer.class, taskId, state);
        return n == null ? 0 : n;
    }
}
