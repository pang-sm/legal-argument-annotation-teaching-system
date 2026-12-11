package com.nju.lawarg.annotation.infrastructure;

import com.nju.lawarg.annotation.domain.Segment;
import com.nju.lawarg.annotation.domain.SegmentationVersion;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class SegmentationRepository {

    private static final RowMapper<SegmentationVersion> VERSION_MAPPER = (rs, i) -> new SegmentationVersion(
            rs.getObject("id", UUID.class),
            rs.getObject("task_id", UUID.class),
            rs.getString("kind"),
            rs.getObject("owner_id", UUID.class),
            rs.getString("state"),
            rs.getObject("scope_id", UUID.class),
            rs.getObject("parent_id", UUID.class),
            rs.getObject("confirmed_by", UUID.class),
            rs.getString("content_hash"),
            rs.getLong("revision"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getObject("confirmation_metric_id", UUID.class));

    private static final RowMapper<Segment> SEGMENT_MAPPER = (rs, i) -> new Segment(
            rs.getObject("id", UUID.class),
            rs.getObject("seg_version_id", UUID.class),
            rs.getInt("ordinal"),
            rs.getInt("start_cp"),
            rs.getInt("end_cp"),
            rs.getString("quote_text"));

    public record ProposalFeedback(UUID proposalId, String note, UUID recordedBy, java.time.Instant recordedAt) {}

    private final JdbcTemplate jdbc;

    public SegmentationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<SegmentationVersion> find(UUID id) {
        return jdbc.query("select * from segmentation_version where id = ?", VERSION_MAPPER, id)
                .stream().findFirst();
    }

    public Optional<SegmentationVersion> findProposal(UUID taskId, UUID ownerId) {
        return jdbc.query("select * from segmentation_version where task_id = ? and owner_id = ? "
                        + "and kind = 'PROPOSAL' order by revision desc, id desc limit 1",
                VERSION_MAPPER, taskId, ownerId).stream().findFirst();
    }

    public List<SegmentationVersion> proposalHistory(UUID taskId) {
        return jdbc.query("""
                select * from segmentation_version where task_id = ? and kind = 'PROPOSAL'
                order by created_at desc, id desc
                """, VERSION_MAPPER, taskId);
    }

    public List<SegmentationVersion> submittedProposals(UUID taskId) {
        return jdbc.query("""
                select p.* from segmentation_version p where p.task_id = ? and p.kind = 'PROPOSAL'
                    and p.state = 'SUBMITTED'
                    and not exists(select 1 from segmentation_proposal_feedback f where f.proposal_id = p.id)
                order by p.created_at, p.id
                """, VERSION_MAPPER, taskId);
    }

    public UUID insertProposal(UUID taskId, UUID scopeId, UUID ownerId, String contentHash) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into segmentation_version (id, task_id, kind, owner_id, state, scope_id,
                                                  content_hash, revision)
                values (?, ?, 'PROPOSAL', ?, 'DRAFT', ?, ?, 1)
                """, id, taskId, ownerId, scopeId, contentHash);
        return id;
    }

    public Optional<ProposalFeedback> feedback(UUID proposalId) {
        return jdbc.query("select * from segmentation_proposal_feedback where proposal_id = ?",
                (rs, row) -> new ProposalFeedback(rs.getObject("proposal_id", UUID.class), rs.getString("note"),
                        rs.getObject("recorded_by", UUID.class), rs.getTimestamp("recorded_at").toInstant()),
                proposalId).stream().findFirst();
    }

    public ProposalFeedback addFeedback(UUID taskId, UUID proposalId, UUID author, String note) {
        jdbc.update("""
                insert into segmentation_proposal_feedback(proposal_id, task_id, recorded_by, note)
                values (?, ?, ?, ?)
                """, proposalId, taskId, author, note);
        return feedback(proposalId).orElseThrow();
    }

    public UUID reviseProposal(SegmentationVersion source) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into segmentation_version (id, task_id, kind, owner_id, state, scope_id, parent_id,
                                                  content_hash, revision)
                values (?, ?, 'PROPOSAL', ?, 'DRAFT', ?, ?, ?, ?)
                """, id, source.taskId(), source.ownerId(), source.scopeId(), source.id(), source.contentHash(),
                source.revision() + 1);
        jdbc.update("""
                insert into segment (id, seg_version_id, ordinal, start_cp, end_cp, quote_text)
                select gen_random_uuid(), ?, ordinal, start_cp, end_cp, quote_text from segment where seg_version_id = ?
                """, id, source.id());
        return id;
    }

    public void updateProposal(UUID id, String contentHash) {
        jdbc.update("update segmentation_version set content_hash = ?, revision = revision + 1, "
                + "updated_at = now() where id = ?", contentHash, id);
    }

    public void markSubmitted(UUID id) {
        jdbc.update("update segmentation_version set state = 'SUBMITTED', revision = revision + 1, "
                + "updated_at = now() where id = ? and state = 'DRAFT'", id);
    }

    public void deleteSegments(UUID segVersionId) {
        jdbc.update("delete from segment where seg_version_id = ?", segVersionId);
    }

    public void insertSegment(UUID segVersionId, int ordinal, int startCp, int endCp, String quote) {
        jdbc.update("insert into segment (id, seg_version_id, ordinal, start_cp, end_cp, quote_text) "
                        + "values (?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(), segVersionId, ordinal, startCp, endCp, quote);
    }

    public List<Integer> boundaryEnds(UUID segVersionId) {
        return jdbc.queryForList("select end_cp from segment where seg_version_id = ? order by end_cp",
                Integer.class, segVersionId);
    }

    public List<Segment> segments(UUID segVersionId) {
        return jdbc.query("select * from segment where seg_version_id = ? order by ordinal",
                SEGMENT_MAPPER, segVersionId);
    }

    public List<SegmentationVersion> confirmedVersions(UUID taskId) {
        return jdbc.query("""
                select * from segmentation_version where task_id = ? and kind = 'UNIFIED' and state = 'CONFIRMED'
                order by created_at desc, id
                """, VERSION_MAPPER, taskId);
    }

    public UUID insertUnified(UUID taskId, UUID scopeId, UUID confirmedBy, String contentHash, UUID metricId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into segmentation_version (id, task_id, kind, owner_id, state, scope_id,
                                                  confirmed_by, content_hash, revision, confirmation_metric_id)
                values (?, ?, 'UNIFIED', null, 'CONFIRMED', ?, ?, ?, 0, ?)
                """, id, taskId, scopeId, confirmedBy, contentHash, metricId);
        return id;
    }

    public void insertSource(UUID unifiedId, UUID proposalId, String note) {
        jdbc.update("insert into segmentation_source (unified_id, proposal_id, decision_note) "
                + "values (?, ?, ?)", unifiedId, proposalId, note);
    }

    public List<UUID> sources(UUID unifiedId) {
        return jdbc.queryForList("select proposal_id from segmentation_source where unified_id = ? order by proposal_id",
                UUID.class, unifiedId);
    }

    public long countSubmittedProposals(UUID taskId) {
        Long n = jdbc.queryForObject("select count(distinct owner_id) from segmentation_version "
                + "where task_id = ? and kind = 'PROPOSAL' and state = 'SUBMITTED'", Long.class, taskId);
        return n == null ? 0 : n;
    }

    public Optional<Timestamp> latestSubmittedAt(UUID segVersionId) {
        List<Timestamp> rows = jdbc.query("select updated_at from segmentation_version where id = ?",
                (rs, i) -> rs.getTimestamp("updated_at"), segVersionId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }
}
