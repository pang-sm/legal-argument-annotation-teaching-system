package com.nju.lawarg.annotation.infrastructure;

import com.nju.lawarg.annotation.domain.AnnotationDraft;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class DraftRepository {

    private static final RowMapper<AnnotationDraft> MAPPER = (rs, i) -> new AnnotationDraft(
            rs.getObject("id", UUID.class),
            rs.getObject("task_id", UUID.class),
            rs.getObject("owner_id", UUID.class),
            rs.getObject("seg_version_id", UUID.class),
            rs.getObject("guide_version_id", UUID.class),
            rs.getString("payload"),
            rs.getString("content_hash"),
            rs.getLong("revision"),
            rs.getTimestamp("updated_at").toInstant());

    private final JdbcTemplate jdbc;

    public DraftRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<AnnotationDraft> find(UUID taskId, UUID ownerId) {
        return jdbc.query("select * from annotation_draft where task_id = ? and owner_id = ?",
                MAPPER, taskId, ownerId).stream().findFirst();
    }

    /** Protects the first save too, when no annotation_draft row can be locked yet. */
    public boolean lockEligibleOwner(UUID ownerId) {
        var active = jdbc.queryForList("""
                select status = 'ACTIVE' from user_account where id = ? for no key update
                """, Boolean.class, ownerId);
        return !active.isEmpty() && active.getFirst() && !jdbc.queryForList("""
                select id from role_grant where user_id = ? and role_code = 'ANNOTATOR'
                    and revoked_at is null for share
                """, UUID.class, ownerId).isEmpty();
    }

    public Optional<AnnotationDraft> lock(UUID taskId, UUID ownerId) {
        return jdbc.query("select * from annotation_draft where task_id = ? and owner_id = ? for update",
                MAPPER, taskId, ownerId).stream().findFirst();
    }

    public void insert(UUID id, UUID taskId, UUID ownerId, UUID segVersionId, UUID guideVersionId,
                       String payload, String contentHash) {
        jdbc.update("""
                insert into annotation_draft (id, task_id, owner_id, seg_version_id, guide_version_id,
                                              payload, content_hash, revision)
                values (?, ?, ?, ?, ?, ?::jsonb, ?, 1)
                """, id, taskId, ownerId, segVersionId, guideVersionId, payload, contentHash);
    }

    public void update(UUID id, UUID segVersionId, UUID guideVersionId, String payload, String contentHash) {
        jdbc.update("""
                update annotation_draft set seg_version_id = ?, guide_version_id = ?, payload = ?::jsonb,
                       content_hash = ?, revision = revision + 1, updated_at = now()
                where id = ?
                """, segVersionId, guideVersionId, payload, contentHash, id);
    }
}
