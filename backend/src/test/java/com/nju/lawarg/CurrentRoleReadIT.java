package com.nju.lawarg;

import com.nju.lawarg.support.AbstractFlowIT;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CurrentRoleReadIT extends AbstractFlowIT {
    @ParameterizedTest
    @ValueSource(strings = {"CREATOR", "ANNOTATOR", "ADJUDICATOR"})
    void revocationRemovesTaskFromOldSessionListAndDetail(String role) {
        World w = world("read-revoke");
        String id = createFormalTask(w, "撤销读取").get("id").toString();
        String login = switch (role) {
            case "CREATOR" -> w.creatorLogin();
            case "ANNOTATOR" -> w.annotatorALogin();
            default -> w.adjudicatorLogin();
        };
        var session = login(login);
        assertThat(api().get(session, "/api/v1/tasks/" + id, Map.class).getStatusCode().value()).isEqualTo(200);
        jdbc.update("update role_grant set revoked_at=now() where user_id=? and role_code=?",
                UUID.fromString(session.userId()), role);
        assertThat(api().get(session, "/api/v1/tasks", List.class).getBody()).isEmpty();
        assertThat(api().get(session, "/api/v1/tasks/" + id, Map.class).getStatusCode().value()).isEqualTo(403);
        assertThat(jdbc.queryForObject("select count(*) from task_member where task_id=? and user_id=? and ended_at is null",
                Integer.class, UUID.fromString(id), UUID.fromString(session.userId()))).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ANNOTATOR", "ADJUDICATOR"})
    void retainedManagerRoleDoesNotKeepRevokedAnnotationCapability(String role) {
        World w = world("capability");
        fixtures.user(w.creatorLogin(), role);
        UUID id = UUID.fromString(createFormalTask(w, "能力同步").get("id").toString());
        if ("ADJUDICATOR".equals(role)) {
            jdbc.update("update task_member set ended_at=now() where task_id=? and member_kind='ADJUDICATOR'", id);
        }
        jdbc.update("insert into task_member(id,task_id,user_id,member_kind) values(?,?,?,?)",
                UUID.randomUUID(), id, w.creatorId(), role);
        var session = login(w.creatorLogin());
        String capability = "ANNOTATOR".equals(role) ? "canAnnotate" : "canAdjudicate";
        assertThat(api().get(session, "/api/v1/tasks/" + id, Map.class).getBody().get(capability)).isEqualTo(true);
        jdbc.update("update role_grant set revoked_at=now() where user_id=? and role_code=?", w.creatorId(), role);
        var detail = api().get(session, "/api/v1/tasks/" + id, Map.class);
        assertThat(detail.getStatusCode().value()).isEqualTo(200);
        assertThat(detail.getBody().get(capability)).isEqualTo(false);
        var listed = (Map<?, ?>) api().get(session, "/api/v1/tasks", List.class).getBody().getFirst();
        assertThat(listed.get(capability)).isEqualTo(false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TEACHER", "STUDENT", "ANNOTATOR"})
    void revocationRemovesTeachingActivityFromOldSessionListAndDetail(String role) {
        String teacher = uniqueLogin("read-teacher"), learner = uniqueLogin("read-learner");
        UUID teacherId = fixtures.user(teacher, "TEACHER");
        UUID learnerId = fixtures.user(learner, "ANNOTATOR".equals(role) ? "ANNOTATOR" : "STUDENT");
        UUID guide = fixtures.guide(teacherId);
        var source = fixtures.document(teacherId, "教学文本", true);
        var created = api().post(login(teacher), "/api/v1/activities", Map.of("name", "角色读取",
                "scopeId", source.scopeId(), "guideVersionId", guide,
                "segments", List.of(Map.of("key", "S1", "startCp", 0, "endCp", 4)),
                "memberIds", List.of(learnerId)), Map.class);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        String id = created.getBody().get("id").toString();
        var session = login("TEACHER".equals(role) ? teacher : learner);
        assertThat(api().get(session, "/api/v1/activities/" + id, Map.class).getStatusCode().value()).isEqualTo(200);
        jdbc.update("update role_grant set revoked_at=now() where user_id=? and role_code=?",
                UUID.fromString(session.userId()), role);
        assertThat(api().get(session, "/api/v1/activities", List.class).getBody()).isEmpty();
        assertThat(api().get(session, "/api/v1/activities/" + id, Map.class).getStatusCode().value()).isEqualTo(404);
    }
}
