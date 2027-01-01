package com.nju.lawarg.annotation.infrastructure;

import com.nju.lawarg.annotation.application.PublishedDemoReader;
import com.nju.lawarg.argument.domain.NormalizedRelations;
import com.nju.lawarg.argument.application.RelationKeys;
import com.nju.lawarg.argument.domain.RelationKind;
import com.nju.lawarg.common.port.SnapshotReadPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class SnapshotRepository {

    public record SnapshotRow(UUID id, UUID taskId, UUID ownerId, String sourceKind, UUID segVersionId,
                              UUID guideVersionId, String contentHash, Instant submittedAt,
                              Long sourceDraftRevision) {
    }

    private final JdbcTemplate jdbc;

    public SnapshotRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insertSnapshot(UUID id, UUID taskId, UUID ownerId, String sourceKind, UUID segVersionId,
                               UUID guideVersionId, String contentHash, Long sourceDraftRevision) {
        jdbc.update("""
                insert into annotation_snapshot (id, task_id, owner_id, source_kind, seg_version_id,
                                                 guide_version_id, content_hash, source_draft_revision)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, taskId, ownerId, sourceKind, segVersionId, guideVersionId, contentHash,
                sourceDraftRevision);
    }

    public void insertElement(UUID snapshotId, UUID segVersionId, UUID segmentId, String labelCode,
                              UUID guideVersionId, String propositionText) {
        jdbc.update("""
                insert into element_annotation (snapshot_id, seg_version_id, segment_id, label_code,
                                               guide_version_id, proposition_text)
                values (?, ?, ?, ?, ?, ?)
                """, snapshotId, segVersionId, segmentId, labelCode, guideVersionId, propositionText);
    }

    public void insertRelation(UUID snapshotId, String nodeId, String kind, String canonicalHash) {
        jdbc.update("insert into relation_expr (snapshot_id, node_id, kind, canonical_hash) "
                + "values (?, ?, ?, ?)", snapshotId, UUID.fromString(nodeId), kind, canonicalHash);
    }

    public void insertArgument(UUID snapshotId, String parentId, int index, String segmentId, String childId) {
        jdbc.update("""
                insert into relation_argument (snapshot_id, parent_node_id, arg_index, segment_id, child_node_id)
                values (?, ?, ?, ?, ?)
                """, snapshotId, UUID.fromString(parentId), index,
                segmentId == null ? null : UUID.fromString(segmentId),
                childId == null ? null : UUID.fromString(childId));
    }

    public void insertRoot(UUID snapshotId, int order, String nodeId) {
        jdbc.update("insert into relation_root (snapshot_id, root_order, node_id) values (?, ?, ?)",
                snapshotId, order, UUID.fromString(nodeId));
    }

    public Optional<SnapshotRow> find(UUID taskId, UUID id) {
        return jdbc.query("""
                        select id, task_id, owner_id, source_kind, seg_version_id, guide_version_id,
                               content_hash, submitted_at, source_draft_revision
                        from annotation_snapshot where task_id = ? and id = ?
                        """,
                (rs, i) -> new SnapshotRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("task_id", UUID.class),
                        rs.getObject("owner_id", UUID.class),
                        rs.getString("source_kind"),
                        rs.getObject("seg_version_id", UUID.class),
                        rs.getObject("guide_version_id", UUID.class),
                        rs.getString("content_hash"),
                        rs.getTimestamp("submitted_at").toInstant(),
                        (Long) rs.getObject("source_draft_revision")),
                taskId, id).stream().findFirst();
    }

    public boolean existsPersonal(UUID taskId, UUID ownerId, UUID segVersionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (
                    select 1 from annotation_snapshot s
                    where s.task_id = ? and s.owner_id = ? and s.seg_version_id = ?
                      and s.source_kind in ('PERSONAL', 'DEMO')
                      and coalesce((select v.state from version_validity v
                          where v.object_kind = 'ANNOTATION_SNAPSHOT' and v.object_id = s.id
                          order by v.event_order desc limit 1), 'VALID') = 'VALID'
                )
                """, Boolean.class, taskId, ownerId, segVersionId));
    }

    public List<SnapshotRow> personal(UUID taskId, UUID segVersionId) {
        return jdbc.query("""
                        select id, task_id, owner_id, source_kind, seg_version_id, guide_version_id,
                               content_hash, submitted_at, source_draft_revision
                        from annotation_snapshot
                        where task_id = ? and seg_version_id = ?
                          and owner_id is not null and source_kind in ('PERSONAL','DEMO')
                        order by submission_order, submitted_at, id
                        """,
                (rs, i) -> new SnapshotRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("task_id", UUID.class),
                        rs.getObject("owner_id", UUID.class),
                        rs.getString("source_kind"),
                        rs.getObject("seg_version_id", UUID.class),
                        rs.getObject("guide_version_id", UUID.class),
                        rs.getString("content_hash"),
                        rs.getTimestamp("submitted_at").toInstant(),
                        (Long) rs.getObject("source_draft_revision")),
                taskId, segVersionId);
    }

    public List<SnapshotReadPort.ArchiveEntry> archive(UUID taskId, UUID readerId, boolean annotator, boolean adjudicator) {
        return jdbc.query("""
                select s.*, u.display_name,
                    coalesce(v.state, 'VALID') = 'VALID' and s.seg_version_id = t.active_seg_id
                    and case when s.source_kind = 'FINAL' then s.id = t.current_final_id
                        when s.source_kind = 'DEMO' then s.id = t.published_demo_id
                        else true end as valid
                from annotation_snapshot s join annotation_task t on t.id = s.task_id
                left join user_account u on u.id = s.owner_id
                left join lateral (select state from version_validity where object_kind = 'ANNOTATION_SNAPSHOT'
                    and object_id = s.id order by event_order desc limit 1) v on true
                where s.task_id = ? and (? or (? and s.owner_id = ?)
                    or (((s.source_kind = 'FINAL' and s.id = t.current_final_id)
                        or (s.source_kind = 'DEMO' and s.id = t.published_demo_id)) and s.seg_version_id = t.active_seg_id
                        and coalesce(v.state, 'VALID') = 'VALID'))
                order by s.submitted_at desc, s.id
                """, (rs, i) -> new SnapshotReadPort.ArchiveEntry(rs.getString("id"), rs.getString("owner_id"),
                rs.getString("owner_id") == null
                        ? ("DEMO".equals(rs.getString("source_kind")) ? "示范版本" : "最终裁定版")
                        : rs.getString("display_name"),
                rs.getString("source_kind"), rs.getTimestamp("submitted_at").toInstant().toString(),
                rs.getString("content_hash"), rs.getBoolean("valid")), taskId, adjudicator, annotator, readerId);
    }

    public boolean existsFinal(UUID taskId) {
        return currentFinal(taskId).filter(id -> "VALID".equals(currentValidity("ANNOTATION_SNAPSHOT", id)))
                .isPresent();
    }

    public Optional<PublishedDemoReader.Source> lockPublishedDemo(UUID snapshotId) {
        return jdbc.query("""
                select t.id, t.scope_id, t.guide_version_id, p.snapshot_id, p.seg_version_id
                from demo_publication p join annotation_task t on t.published_demo_id = p.snapshot_id
                where p.snapshot_id = ? and t.kind = 'DEMO' and p.seg_version_id = t.active_seg_id
                  and coalesce((select v.state from version_validity v
                    where v.object_kind = 'ANNOTATION_SNAPSHOT' and v.object_id = p.snapshot_id
                    order by v.event_order desc limit 1), 'VALID') = 'VALID'
                for share of t
                """, (rs, i) -> {
            UUID segmentation = rs.getObject("seg_version_id", UUID.class);
            return new PublishedDemoReader.Source(rs.getObject("id", UUID.class),
                    rs.getObject("scope_id", UUID.class), rs.getObject("guide_version_id", UUID.class),
                    rs.getObject("snapshot_id", UUID.class), segmentation, demoSegments(segmentation));
        }, snapshotId).stream().findFirst();
    }

    private List<PublishedDemoReader.Segment> demoSegments(UUID segmentationId) {
        return jdbc.query("""
                select id, ordinal, start_cp, end_cp, quote_text
                from segment where seg_version_id = ? order by ordinal
                """, (rs, i) -> new PublishedDemoReader.Segment(rs.getObject("id", UUID.class), rs.getInt("ordinal"),
                rs.getInt("start_cp"), rs.getInt("end_cp"), rs.getString("quote_text")), segmentationId);
    }

    public boolean hasDemoPublication(UUID taskId, UUID snapshotId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from demo_publication where task_id = ? and snapshot_id = ?)
                """, Boolean.class, taskId, snapshotId));
    }

    public int countSubmittedAnnotators(UUID taskId, UUID segVersionId) {
        Integer n = jdbc.queryForObject("select count(distinct owner_id) from annotation_snapshot "
                + "where task_id = ? and seg_version_id = ? and source_kind in ('PERSONAL','DEMO')",
                Integer.class, taskId, segVersionId);
        return n == null ? 0 : n;
    }

    public SnapshotReadPort.SnapshotView load(UUID taskId, UUID snapshotId) {
        SnapshotRow row = find(taskId, snapshotId)
                .orElseThrow(() -> com.nju.lawarg.common.ApiException.notFound("提交不存在"));
        List<SnapshotReadPort.ElementItem> elements = new ArrayList<>();
        jdbc.query("""
                select e.segment_id, e.label_code, e.proposition_text
                from element_annotation e join segment s on s.id = e.segment_id and s.seg_version_id = e.seg_version_id
                where e.snapshot_id = ? order by s.ordinal
                """,
                rs -> {
                    elements.add(new SnapshotReadPort.ElementItem(
                            rs.getObject("segment_id", UUID.class).toString(),
                            rs.getString("label_code"),
                            rs.getString("proposition_text")));
                }, snapshotId);

        Map<UUID, String> kinds = new LinkedHashMap<>();
        jdbc.query("select node_id, kind from relation_expr where snapshot_id = ? order by node_id",
                rs -> {
                    kinds.put(rs.getObject("node_id", UUID.class), rs.getString("kind"));
                }, snapshotId);

        Map<UUID, List<SnapshotReadPort.ArgumentItem>> args = new LinkedHashMap<>();
        jdbc.query("select parent_node_id, arg_index, segment_id, child_node_id from relation_argument "
                        + "where snapshot_id = ? order by parent_node_id, arg_index",
                rs -> {
                    UUID parent = rs.getObject("parent_node_id", UUID.class);
                    UUID segment = rs.getObject("segment_id", UUID.class);
                    UUID child = rs.getObject("child_node_id", UUID.class);
                    args.computeIfAbsent(parent, k -> new ArrayList<>())
                            .add(new SnapshotReadPort.ArgumentItem(rs.getInt("arg_index"),
                                    segment != null ? segment.toString() : child.toString(),
                                    child != null));
                }, snapshotId);

        List<SnapshotReadPort.RelationItem> relations = new ArrayList<>();
        for (var entry : kinds.entrySet()) {
            relations.add(new SnapshotReadPort.RelationItem(entry.getKey().toString(), entry.getValue(),
                    args.getOrDefault(entry.getKey(), List.of())));
        }
        List<String> roots = new ArrayList<>();
        jdbc.query("select node_id from relation_root where snapshot_id = ? order by root_order",
                rs -> {
                    roots.add(rs.getObject("node_id", UUID.class).toString());
                }, snapshotId);

        boolean valid = "VALID".equals(currentValidity("ANNOTATION_SNAPSHOT", snapshotId));
        return new SnapshotReadPort.SnapshotView(row.id(), row.taskId(), row.ownerId(), row.sourceKind(),
                row.segVersionId(), row.guideVersionId(), row.contentHash(), row.submittedAt(),
                elements, relations, roots, valid);
    }

    private String currentValidity(String objectKind, UUID objectId) {
        List<String> states = jdbc.queryForList("select state from version_validity "
                        + "where object_kind = ? and object_id = ? order by event_order desc limit 1",
                String.class, objectKind, objectId);
        return states.isEmpty() ? "VALID" : states.get(0);
    }

    public List<Integer> segmentEnds(UUID segVersionId) {
        return jdbc.queryForList("select end_cp from segment where seg_version_id = ? order by ordinal",
                Integer.class, segVersionId);
    }

    public Map<String, Integer> segmentOrdinals(UUID segVersionId) {
        return jdbc.query("select id, ordinal from segment where seg_version_id = ?", rs -> {
            Map<String, Integer> ordinals = new HashMap<>();
            while (rs.next()) ordinals.put(rs.getString("id"), rs.getInt("ordinal"));
            return ordinals;
        }, segVersionId);
    }

    /** 写入快照时把规范关系同时落成关系表、参数表与根表。 */
    public void insertNormalized(UUID snapshotId, UUID segVersionId, UUID guideVersionId,
                                 List<SnapshotReadPort.ElementItem> elements,
                                 NormalizedRelations relations) {
        for (var e : elements) {
            insertElement(snapshotId, segVersionId, UUID.fromString(e.segmentId()), e.labelCode(),
                    guideVersionId, e.propositionText());
        }
        var keys = relations.nodes().stream().anyMatch(node -> node.kind() == RelationKind.I)
                ? RelationKeys.of(relations, segmentOrdinals(segVersionId)::get).comparison()
                : relations.canonicalByNode();
        for (var node : relations.nodes()) {
            // 原始参数单独保存，规范比较键使用固定切割最大序号代表。
            insertRelation(snapshotId, node.nodeId(), node.kind().name(),
                    com.nju.lawarg.common.Hashes.sha256(keys.getOrDefault(node.nodeId(), node.canonicalKey())));
        }
        for (var node : relations.nodes()) {
            int index = 0;
            for (var arg : node.args()) {
                if (arg instanceof NormalizedRelations.SegmentArg segment) {
                    insertArgument(snapshotId, node.nodeId(), index++, segment.segmentId(), null);
                } else if (arg instanceof NormalizedRelations.NodeArg child) {
                    insertArgument(snapshotId, node.nodeId(), index++, null, child.nodeId());
                }
            }
        }
        int order = 0;
        for (String root : relations.roots()) {
            insertRoot(snapshotId, order++, root);
        }
    }

    public Optional<UUID> currentFinal(UUID taskId) {
        List<UUID> rows = jdbc.queryForList("select current_final_id from annotation_task where id = ? "
                + "and current_final_id is not null", UUID.class, taskId);
        return rows.stream().findFirst();
    }
}
