package com.nju.lawarg.adjudication.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.common.Json;
import com.nju.lawarg.common.port.ResultEvidencePort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

/** Read the evidence fixed by the requested snapshot. Never substitute the current adjudication draft. */
@Repository
public class ResultEvidenceRepository implements ResultEvidencePort {
    private final JdbcTemplate jdbc;

    public ResultEvidenceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Long sourceDraftRevision(UUID taskId, UUID snapshotId) {
        return jdbc.queryForObject("select source_draft_revision from annotation_snapshot where task_id = ? and id = ?",
                Long.class, taskId, snapshotId);
    }

    @Override
    public Segmentation segmentation(UUID id) {
        return jdbc.queryForObject("""
                select scope_id, content_hash, parent_id, confirmed_by from segmentation_version where id = ?
                """, (rs, i) -> new Segmentation(rs.getObject("scope_id", UUID.class), rs.getString("content_hash"),
                rs.getObject("parent_id", UUID.class), rs.getObject("confirmed_by", UUID.class)), id);
    }

    @Override
    public List<ProposalSource> proposalSources(UUID unifiedId) {
        return jdbc.query("""
                select p.id, p.owner_id, p.scope_id, p.revision, p.content_hash, t.guide_version_id, link.decision_note
                from segmentation_source link join segmentation_version p on p.id = link.proposal_id
                join annotation_task t on t.id = p.task_id where link.unified_id = ?
                order by p.created_at, p.id
                """, (rs, i) -> new ProposalSource(rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class),
                rs.getObject("scope_id", UUID.class), rs.getObject("guide_version_id", UUID.class),
                rs.getLong("revision"), rs.getString("content_hash"), rs.getString("decision_note")), unifiedId);
    }

    @Override
    public List<ValidityEvent> validityHistory(UUID id) {
        return jdbc.query("""
                select * from version_validity where object_kind = 'ANNOTATION_SNAPSHOT' and object_id = ?
                order by event_order
                """, (rs, i) -> new ValidityEvent(rs.getString("state"), rs.getString("reason_code"),
                rs.getObject("basis_id", UUID.class), rs.getObject("changed_by", UUID.class),
                rs.getTimestamp("created_at").toInstant().toString()), id);
    }

    @Override
    public FinalEvidence finalEvidence(UUID id) {
        return jdbc.queryForObject("""
                select coalesce(f.finalized_by, (select a.actor_id from audit_event a
                    where a.resource_id = s.id and a.resource_kind = 'ANNOTATION_SNAPSHOT'
                    and a.action = 'FINAL_SNAPSHOT_CREATED' order by a.occurred_at limit 1)) as actor,
                    f.previous_snapshot_id, n.snapshot_id as replacement_id, f.last_decision_order, f.reviews,
                    coalesce((select jsonb_agg(m.decision_id order by d.decision_order)
                        from final_snapshot_decision m join adjudication_decision d on d.id = m.decision_id
                        where m.final_snapshot_id = s.id), '[]'::jsonb) as decision_ids
                from annotation_snapshot s left join finalization_evidence f on f.snapshot_id = s.id
                left join finalization_evidence n on n.previous_snapshot_id = s.id where s.id = ?
                """, (rs, i) -> new FinalEvidence(rs.getObject("actor", UUID.class),
                rs.getObject("previous_snapshot_id", UUID.class), rs.getObject("replacement_id", UUID.class),
                rs.getObject("last_decision_order", Long.class),
                rs.getString("reviews") == null ? null : Json.readTree(rs.getString("reviews")),
                Json.readTree(rs.getString("decision_ids"))), id);
    }

    @Override
    public ComparisonEvidence comparisonEvidence(UUID finalId, boolean includeSources) {
        var rounds = jdbc.query("""
                select r.id, r.revision_no, count(m.snapshot_id) as source_count
                from comparison_round_final f join comparison_round r on r.id = f.round_id
                join comparison_round_member m on m.round_id = r.id
                where f.final_snapshot_id = ? group by r.id, r.revision_no
                """, (rs, i) -> new ComparisonEvidence(rs.getObject("id", UUID.class),
                rs.getLong("revision_no"), rs.getInt("source_count"), List.of()), finalId);
        if (rounds.isEmpty()) return null;
        var round = rounds.getFirst();
        if (!includeSources) return round;
        var sources = jdbc.query("""
                select m.snapshot_id, m.owner_id, s.content_hash, s.submitted_at
                from comparison_round_member m join annotation_snapshot s on s.id = m.snapshot_id
                where m.round_id = ? order by s.submission_order
                """, (rs, i) -> new ComparisonSource(rs.getObject("snapshot_id", UUID.class),
                rs.getObject("owner_id", UUID.class), rs.getString("content_hash"),
                rs.getTimestamp("submitted_at").toInstant().toString()), round.id());
        return new ComparisonEvidence(round.id(), round.revision(), round.sourceCount(), sources);
    }

    /** Old versions have links to effective decisions only. New versions also bind the ordered log prefix. */
    @Override
    public List<JsonNode> decisions(UUID finalId, UUID taskId, UUID segId, Long boundary) {
        return jdbc.query("""
                select jsonb_build_object(
                    'id', d.id, 'action', d.action, 'targetKind', d.target_kind, 'targetKey', d.target_key,
                    'sourceSnapshotId', d.source_snapshot_id, 'sourceItemId', d.source_item_id,
                    'sourceOwnerId', s.owner_id, 'sourceContentHash', s.content_hash,
                    'sourceSubmittedAt', s.submitted_at, 'sourceDraftRevision', s.source_draft_revision,
                    'sourceSegVersionId', s.seg_version_id,
                    'sourceGuideVersionId', s.guide_version_id, 'decidedValue', d.decided_value,
                    'reason', d.reason, 'decidedBy', d.decided_by, 'createdAt', d.created_at,
                    'previousDecisionId', d.previous_decision_id, 'appliedToFinal', m.decision_id is not null)
                from adjudication_decision d
                left join final_snapshot_decision m on m.decision_id = d.id and m.final_snapshot_id = ?
                left join annotation_snapshot s on s.id = d.source_snapshot_id and s.task_id = d.task_id
                where d.task_id = ? and d.seg_version_id = ?
                  and d.comparison_round_id is not distinct from
                      (select round_id from comparison_round_final where final_snapshot_id = ?)
                  and (d.decision_order <= ? or m.decision_id is not null)
                order by d.decision_order
                """, (rs, i) -> Json.readTree(rs.getString(1)), finalId, taskId, segId, finalId, boundary);
    }
}
