package com.nju.lawarg.task.infrastructure;

import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.task.domain.AnnotationTask;
import com.nju.lawarg.task.domain.TaskMember;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TaskRepository {

    private static final RowMapper<AnnotationTask> TASK_MAPPER = (rs, i) -> new AnnotationTask(
            rs.getObject("id", UUID.class),
            rs.getString("name"),
            rs.getObject("scope_id", UUID.class),
            rs.getObject("guide_version_id", UUID.class),
            rs.getString("kind"),
            rs.getObject("created_by", UUID.class),
            rs.getObject("active_seg_id", UUID.class),
            rs.getObject("current_final_id", UUID.class),
            rs.getObject("demo_prepared_id", UUID.class),
            rs.getObject("demo_prepared_revision", Long.class),
            rs.getObject("published_demo_id", UUID.class),
            rs.getString("demo_state"),
            rs.getLong("revision"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant());

    private static final RowMapper<TaskMember> MEMBER_MAPPER = (rs, i) -> new TaskMember(
            rs.getObject("id", UUID.class),
            rs.getObject("task_id", UUID.class),
            rs.getObject("user_id", UUID.class),
            rs.getString("member_kind"),
            rs.getTimestamp("assigned_at").toInstant(),
            rs.getTimestamp("ended_at") == null ? null : rs.getTimestamp("ended_at").toInstant());

    private final JdbcTemplate jdbc;

    public TaskRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(AnnotationTask task) {
        jdbc.update("""
                insert into annotation_task (id, name, scope_id, guide_version_id, kind, created_by,
                                             active_seg_id, current_final_id, demo_state, revision)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, task.id(), task.name(), task.scopeId(), task.guideVersionId(), task.kind(),
                task.createdBy(), task.activeSegId(), task.currentFinalId(), task.demoState(), task.revision());
    }

    public void insertMember(UUID taskId, UUID userId, String memberKind) {
        jdbc.update("insert into task_member (id, task_id, user_id, member_kind) values (?, ?, ?, ?)",
                UUID.randomUUID(), taskId, userId, memberKind);
    }

    public int endMember(UUID taskId, UUID userId, String memberKind) {
        return jdbc.update("update task_member set ended_at = now() "
                + "where task_id = ? and user_id = ? and member_kind = ? and ended_at is null",
                taskId, userId, memberKind);
    }

    public Optional<AnnotationTask> find(UUID id) {
        return jdbc.query("select * from annotation_task where id = ?", TASK_MAPPER, id).stream().findFirst();
    }

    /** 任务行锁：所有结构写操作先锁 task 行，避免“校验通过后切割被替换”的竞态。 */
    public Optional<AnnotationTask> lock(UUID id) {
        return jdbc.query("select * from annotation_task where id = ? for update", TASK_MAPPER, id)
                .stream().findFirst();
    }

    public Optional<AnnotationTask> lockShared(UUID id) {
        return jdbc.query("select * from annotation_task where id = ? for share", TASK_MAPPER, id)
                .stream().findFirst();
    }

    public void setActiveSegmentation(UUID taskId, UUID activeSegId) {
        jdbc.update("update annotation_task set active_seg_id = ?, current_final_id = null, "
                        + "demo_prepared_id = null, demo_prepared_revision = null, published_demo_id = null, "
                        + "demo_state = case when kind = 'DEMO' then 'PREPARING' else demo_state end, "
                        + "revision = revision + 1, updated_at = now() where id = ?", activeSegId, taskId);
    }

    public void setFinalSnapshot(UUID taskId, UUID currentFinalId) {
        jdbc.update("update annotation_task set current_final_id = ?, "
                        + "revision = revision + 1, updated_at = now() where id = ?",
                currentFinalId, taskId);
    }

    public void setDemoPreparation(UUID taskId, UUID snapshotId, Long preparedRevision) {
        jdbc.update("""
                update annotation_task set demo_prepared_id = ?, demo_prepared_revision = ?, published_demo_id = null,
                    demo_state = case
                      when demo_state = 'PUBLISHED' or (demo_prepared_id is not null and demo_state = 'IN_REVIEW')
                        then 'PREPARING'
                      else demo_state
                    end, revision = revision + 1, updated_at = now()
                where id = ?
                """, snapshotId, preparedRevision, taskId);
    }

    public boolean validDemoPreparation(UUID snapshotId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from annotation_snapshot s where s.id = ? and s.source_kind = 'DEMO'
                    and s.owner_id is null and coalesce((select v.state from version_validity v
                    where v.object_kind = 'ANNOTATION_SNAPSHOT' and v.object_id = s.id
                    order by v.event_order desc limit 1), 'VALID') = 'VALID')
                """, Boolean.class, snapshotId));
    }

    public void publishDemo(AnnotationTask task, UUID reviewer, String note) {
        jdbc.update("""
                insert into demo_publication(snapshot_id, task_id, seg_version_id, guide_version_id, reviewed_by, review_note)
                values (?, ?, ?, ?, ?, ?)
                """, task.demoPreparedId(), task.id(), task.activeSegId(), task.guideVersionId(), reviewer, note);
        jdbc.update("""
                update annotation_task set published_demo_id = demo_prepared_id, demo_state = 'PUBLISHED',
                    revision = revision + 1, updated_at = now() where id = ?
                """, task.id());
    }

    public void setDemoState(UUID taskId, String state) {
        jdbc.update("update annotation_task set demo_state = ?, revision = revision + 1, "
                + "updated_at = now() where id = ?", state, taskId);
    }

    public void bumpRevision(UUID taskId) {
        jdbc.update("update annotation_task set revision = revision + 1, updated_at = now() where id = ?", taskId);
    }

    public List<TaskMember> members(UUID taskId) {
        return jdbc.query("select * from task_member where task_id = ? order by assigned_at", MEMBER_MAPPER, taskId);
    }

    public List<TaskMember> activeMembers(UUID taskId) {
        return jdbc.query("select * from task_member where task_id = ? and ended_at is null "
                + "order by assigned_at", MEMBER_MAPPER, taskId);
    }

    public List<AnnotationTask> tasksVisibleTo(UUID userId) {
        return jdbc.query("""
                select distinct t.* from annotation_task t
                left join task_member m on m.task_id = t.id and m.ended_at is null
                where t.created_by = ? or m.user_id = ?
                order by t.created_at desc
                """, TASK_MAPPER, userId, userId);
    }

    public PageView<UUID> pageVisible(UUID userId, boolean creator, boolean annotator, boolean adjudicator,
                                      boolean teacher, String kind, String stage, String keyword,
                                      boolean pending, PageRequest page) {
        var sql = new NamedParameterJdbcTemplate(jdbc);
        var parameters = new MapSqlParameterSource()
                .addValue("userId", userId).addValue("creator", creator).addValue("annotator", annotator)
                .addValue("adjudicator", adjudicator).addValue("teacher", teacher)
                .addValue("kind", kind).addValue("stage", stage)
                .addValue("keyword", keyword).addValue("pending", pending)
                .addValue("size", page.pageSize()).addValue("offset", page.offset());
        String filtered = """
                from annotation_task t
                cross join lateral (
                    select
                      exists(select 1 from task_member m where m.task_id=t.id and m.user_id=:userId
                          and m.ended_at is null and m.member_kind='ANNOTATOR') and :annotator as own_annotation,
                      exists(select 1 from task_member m where m.task_id=t.id and m.user_id=:userId
                          and m.ended_at is null and m.member_kind='ADJUDICATOR') and :adjudicator as own_review,
                      :creator and (t.created_by=:userId or exists(select 1 from task_member m
                          where m.task_id=t.id and m.user_id=:userId and m.ended_at is null
                          and m.member_kind='MANAGER')) as own_management
                ) rights
                where (rights.own_annotation or rights.own_review or rights.own_management
                    or (:teacher and t.kind='DEMO' and t.demo_state='PUBLISHED'))
                  and (cast(:kind as text) is null or t.kind=:kind)
                  and (:keyword='' or strpos(lower(t.name), lower(:keyword)) > 0 or exists(
                      select 1 from reason_scope sc
                      join document_revision dr on dr.id=sc.document_revision_id
                      join case_document d on d.id=dr.document_id
                      where sc.id=t.scope_id and strpos(lower(d.title), lower(:keyword)) > 0))
                  -- Match TaskViewService role precedence. A prepared demo still needs review.
                  and (not :pending or case
                    when t.current_final_id is not null or t.published_demo_id is not null then false
                    when rights.own_management then t.demo_prepared_id is not null
                        and t.demo_state in ('PREPARING','REJECTED')
                    when rights.own_review then t.demo_prepared_id is null or t.demo_state='IN_REVIEW'
                    when not rights.own_annotation or t.demo_prepared_id is not null then false
                    when t.active_seg_id is null then not coalesce((
                        select p.state='SUBMITTED' and not exists(
                            select 1 from segmentation_proposal_feedback f where f.proposal_id=p.id)
                        from segmentation_version p
                        where p.task_id=t.id and p.owner_id=:userId and p.kind='PROPOSAL'
                        order by p.revision desc, p.id desc limit 1), false)
                    else not exists(select 1 from annotation_snapshot s
                        where s.task_id=t.id and s.owner_id=:userId and s.seg_version_id=t.active_seg_id
                          and s.source_kind in ('PERSONAL','DEMO')
                          and coalesce((select v.state from version_validity v
                              where v.object_kind='ANNOTATION_SNAPSHOT' and v.object_id=s.id
                              order by v.event_order desc limit 1), 'VALID')='VALID') end)
                  and (cast(:stage as text) is null or :stage = case
                    when t.kind='DEMO' and t.demo_state='PUBLISHED' then 'COMPLETED'
                    when t.kind='FORMAL' and t.current_final_id is not null then 'COMPLETED'
                    when t.active_seg_id is null then 'SEGMENTATION'
                    when t.demo_state='IN_REVIEW' or t.demo_prepared_id is not null then 'ADJUDICATION'
                    when exists(select 1 from comparison_round r where r.task_id=t.id
                          and r.state='FROZEN' and r.seg_version_id=t.active_seg_id
                          and r.guide_version_id=t.guide_version_id) then 'ADJUDICATION'
                    when (select count(distinct s.owner_id) from annotation_snapshot s
                          join task_member m on m.task_id=s.task_id and m.user_id=s.owner_id
                               and m.member_kind='ANNOTATOR' and m.ended_at is null
                          where s.task_id=t.id and s.seg_version_id=t.active_seg_id
                            and s.source_kind in ('PERSONAL', 'DEMO')
                            and (rights.own_management or rights.own_review or s.owner_id=:userId)
                            and coalesce((select v.state from version_validity v
                                where v.object_kind='ANNOTATION_SNAPSHOT' and v.object_id=s.id
                                order by v.event_order desc limit 1), 'VALID') = 'VALID')
                        >= case when t.kind='DEMO' or not (rights.own_management or rights.own_review)
                                then 1 else 2 end then 'ADJUDICATION'
                    else 'ANNOTATION' end)
                """;
        long total = sql.queryForObject("select count(*) " + filtered, parameters, Long.class);
        List<UUID> items = sql.queryForList("select t.id " + filtered
                + " order by t.created_at desc, t.id desc limit :size offset :offset", parameters, UUID.class);
        return PageView.of(page, items, total);
    }

    public List<AnnotationTask> publishedDemos() {
        return jdbc.query("select * from annotation_task where kind = 'DEMO' and published_demo_id is not null "
                + "order by updated_at desc", TASK_MAPPER);
    }

    public List<UUID> annotatorIds(UUID taskId) {
        return jdbc.queryForList("select user_id from task_member where task_id = ? "
                + "and member_kind = 'ANNOTATOR' and ended_at is null order by assigned_at", UUID.class, taskId);
    }

    public Optional<UUID> adjudicatorId(UUID taskId) {
        return jdbc.queryForList("select user_id from task_member where task_id = ? "
                        + "and member_kind = 'ADJUDICATOR' and ended_at is null", UUID.class, taskId)
                .stream().findFirst();
    }

    public boolean hasActiveMember(UUID taskId, UUID userId, String kind) {
        Integer n = jdbc.queryForObject("select count(*) from task_member where task_id = ? and user_id = ? "
                + "and member_kind = ? and ended_at is null", Integer.class, taskId, userId, kind);
        return n != null && n > 0;
    }
}
