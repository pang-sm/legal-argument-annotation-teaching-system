package com.nju.lawarg.task.infrastructure;

import com.nju.lawarg.task.domain.AnnotationTask;
import com.nju.lawarg.task.domain.TaskMember;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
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
                        + "demo_state = case when demo_state = 'PUBLISHED' then 'PREPARING' else demo_state end, "
                        + "revision = revision + 1, updated_at = now() where id = ?", activeSegId, taskId);
    }

    public void setFinalSnapshot(UUID taskId, UUID currentFinalId) {
        jdbc.update("update annotation_task set current_final_id = ?, "
                        + "demo_state = case when current_final_id is not null and current_final_id is distinct from ?::uuid "
                        + "and demo_state in ('PUBLISHED', 'IN_REVIEW') then 'PREPARING' else demo_state end, "
                        + "revision = revision + 1, updated_at = now() where id = ?",
                currentFinalId, currentFinalId, taskId);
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

    public List<AnnotationTask> publishedDemos() {
        return jdbc.query("select * from annotation_task where kind = 'DEMO' and demo_state = 'PUBLISHED' "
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
