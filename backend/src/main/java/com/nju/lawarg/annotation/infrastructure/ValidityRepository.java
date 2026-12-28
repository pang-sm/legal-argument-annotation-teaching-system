package com.nju.lawarg.annotation.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

/** 追加式有效性记录：取最新事件推导当前状态，历史失效不等于删除。 */
@Repository
public class ValidityRepository {

    private final JdbcTemplate jdbc;

    public ValidityRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void append(String objectKind, UUID objectId, String state, String reasonCode,
                       UUID basisId, UUID changedBy) {
        jdbc.update("""
                insert into version_validity (id, object_kind, object_id, state, reason_code, basis_id, changed_by)
                values (?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), objectKind, objectId, state, reasonCode, basisId, changedBy);
    }

    public String current(String objectKind, UUID objectId) {
        List<String> states = jdbc.queryForList("select state from version_validity "
                        + "where object_kind = ? and object_id = ? order by event_order desc limit 1",
                String.class, objectKind, objectId);
        return states.isEmpty() ? "VALID" : states.get(0);
    }

    /** 旧版重建复用草稿 ID，最后一次失效事件的依据是替换后的统一切割。 */
    public boolean invalidatedBySegmentation(UUID draftId, UUID segmentationId) {
        return jdbc.queryForList("""
                select state = 'STALE' and reason_code = 'SEGMENTATION_REPLACED' and basis_id = ?
                from version_validity where object_kind = 'ANNOTATION_DRAFT' and object_id = ?
                order by event_order desc limit 1
                """, Boolean.class, segmentationId, draftId).contains(Boolean.TRUE);
    }

    public List<String> history(String objectKind, UUID objectId) {
        return jdbc.queryForList("select state from version_validity where object_kind = ? "
                + "and object_id = ? order by event_order", String.class, objectKind, objectId);
    }

    /**
     * 切换统一切割后，把引用旧切割的草稿、个人提交、最终结果与裁定草稿标记为历史失效。
     * 只追加记录，不删除任何正文。
     */
    public int invalidateDownstream(UUID taskId, UUID newSegVersionId, UUID actorId, UUID basisId) {
        int count = 0;
        count += jdbc.update("""
                insert into version_validity (id, object_kind, object_id, state, reason_code, basis_id, changed_by)
                select gen_random_uuid(), 'ANNOTATION_DRAFT', d.id, 'STALE', 'SEGMENTATION_REPLACED', ?, ?
                from annotation_draft d
                where d.task_id = ? and d.seg_version_id <> ?
                """, basisId, actorId, taskId, newSegVersionId);
        count += jdbc.update("""
                insert into version_validity (id, object_kind, object_id, state, reason_code, basis_id, changed_by)
                select gen_random_uuid(), 'ANNOTATION_SNAPSHOT', s.id, 'STALE', 'SEGMENTATION_REPLACED', ?, ?
                from annotation_snapshot s
                where s.task_id = ? and s.seg_version_id <> ?
                  and coalesce((select v.state from version_validity v
                    where v.object_kind = 'ANNOTATION_SNAPSHOT' and v.object_id = s.id
                    order by v.event_order desc limit 1), 'VALID') = 'VALID'
                """, basisId, actorId, taskId, newSegVersionId);
        count += jdbc.update("""
                insert into version_validity (id, object_kind, object_id, state, reason_code, basis_id, changed_by)
                select gen_random_uuid(), 'ADJUDICATION_DRAFT', a.id, 'STALE', 'SEGMENTATION_REPLACED', ?, ?
                from adjudication_draft a
                where a.task_id = ? and a.seg_version_id <> ?
                """, basisId, actorId, taskId, newSegVersionId);
        return count;
    }
}
