package com.nju.lawarg;

import com.nju.lawarg.support.AbstractFlowIT;
import com.nju.lawarg.support.TestApi;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TeachingIT extends AbstractFlowIT {

    private record Setup(String teacherLogin, String studentOneLogin, String studentTwoLogin,
                         UUID activityId, String firstKey, String secondKey, String relationId,
                         List<Map<String, Object>> plan) {
    }

    private Setup createActivity(String prefix, boolean withMembers) {
        String teacher = uniqueLogin(prefix + "-teacher");
        String studentOne = uniqueLogin(prefix + "-student1");
        String studentTwo = uniqueLogin(prefix + "-student2");
        UUID teacherId = fixtures.user(teacher, "TEACHER");
        UUID studentOneId = fixtures.user(studentOne, "STUDENT");
        UUID studentTwoId = fixtures.user(studentTwo, "STUDENT");
        UUID creatorId = fixtures.user(uniqueLogin(prefix + "-creator"), "CREATOR");
        UUID guideId = fixtures.guide(creatorId);
        var document = fixtures.document(creatorId, "丙".repeat(60), true);

        List<Map<String, Object>> plan = new ArrayList<>();
        plan.add(Map.of("key", "S1", "startCp", 0, "endCp", 20));
        plan.add(Map.of("key", "S2", "startCp", 20, "endCp", 40));
        plan.add(Map.of("key", "S3", "startCp", 40, "endCp", 60));

        TestApi.Session teacherSession = login(teacher);
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("name", prefix + " 教学活动");
        body.put("scopeId", document.scopeId().toString());
        body.put("guideVersionId", guideId.toString());
        body.put("segments", plan);
        body.put("memberIds", withMembers ? List.of(studentOneId.toString(), studentTwoId.toString())
                : List.of());
        ResponseEntity<Map> created = api().post(teacherSession, "/api/v1/activities", body, Map.class);
        assertThat(created.getStatusCode().value()).as(String.valueOf(created.getBody())).isEqualTo(201);
        UUID activityId = UUID.fromString(String.valueOf(created.getBody().get("id")));

        String relationId = UUID.randomUUID().toString();
        List<Map<String, Object>> items = List.of(
                Map.of("itemKey", "S1", "dimension", "ELEMENT_LABEL",
                        "expectedValue", Map.of("labelCode", "SF"), "guideSection", "§4.2", "enabled", true),
                Map.of("itemKey", "S2", "dimension", "ELEMENT_LABEL",
                        "expectedValue", Map.of("labelCode", "SM"), "guideSection", "§4.2", "enabled", true),
                Map.of("itemKey", "REL", "dimension", "RELATION_KEY",
                        "expectedValue", Map.of("canonicalKey", "S(P:S1,P:S2)"),
                        "guideSection", "§5.1.1", "enabled", true));
        ResponseEntity<Map> key = api().post(teacherSession,
                "/api/v1/activities/" + activityId + "/answer-keys", Map.of("items", items), Map.class);
        assertThat(key.getStatusCode().value()).as(String.valueOf(key.getBody())).isEqualTo(201);
        String keyId = String.valueOf(key.getBody().get("id"));
        api().post(teacherSession, "/api/v1/activities/" + activityId + "/answer-keys/" + keyId + "/publish",
                Map.of(), Map.class);
        return new Setup(teacher, studentOne, studentTwo, activityId, "S1", "S2", relationId, plan);
    }

    private Map<String, Object> attemptPayload(String relationId, String firstLabel, boolean withRelation) {
        List<Map<String, Object>> elements = List.of(
                Map.of("segmentKey", "S1", "labelCode", firstLabel),
                Map.of("segmentKey", "S2", "labelCode", "SM"),
                Map.of("segmentKey", "S3", "labelCode", "GM-L"));
        List<Map<String, Object>> relations = withRelation
                ? List.of(Map.of("id", relationId, "kind", "S", "args", List.of(
                        Map.of("segmentKey", "S1"), Map.of("segmentKey", "S2"))))
                : List.of();
        return Map.of("schemaVersion", "1.0", "elements", elements, "relationNodes", relations,
                "roots", withRelation ? List.of(relationId) : List.of());
    }

    @Test
    void studentCanSubmitIndependentAttemptAndReceivesItemisedFeedback() {
        Setup setup = createActivity("teach", true);
        TestApi.Session student = login(setup.studentOneLogin());

        // 提交前看不到标准答案
        ResponseEntity<Map> keyAccess = api().get(student,
                "/api/v1/activities/" + setup.activityId() + "/answer-keys/current", Map.class);
        assertThat(keyAccess.getStatusCode().value()).isEqualTo(403);

        ResponseEntity<Map> saved = api().put(student,
                "/api/v1/activities/" + setup.activityId() + "/attempts/me",
                Map.of("payload", attemptPayload(setup.relationId(), "SF", true), "expectedRevision", 0),
                0L, Map.class);
        assertThat(saved.getStatusCode().value()).as(String.valueOf(saved.getBody())).isEqualTo(200);
        assertThat(saved.getBody().get("submitted")).isEqualTo(false);
        assertThat(saved.getBody().get("snapshotId")).isNull();

        ResponseEntity<Map> submitted = api().post(student,
                "/api/v1/activities/" + setup.activityId() + "/attempts/submit",
                Map.of("revision", 1, "operationId", UUID.randomUUID().toString()), Map.class);
        assertThat(submitted.getStatusCode().value()).as(String.valueOf(submitted.getBody())).isEqualTo(200);
        String snapshotId = String.valueOf(submitted.getBody().get("snapshotId"));

        List<Map<String, Object>> feedback = api().get(student,
                "/api/v1/training-snapshots/" + snapshotId + "/feedback", List.class).getBody();
        assertThat(feedback).hasSize(3);
        assertThat(feedback).allMatch(f -> Boolean.TRUE.equals(f.get("correct")));

        // 他人不能读取该私人反馈
        ResponseEntity<Map> other = api().get(login(setup.studentTwoLogin()),
                "/api/v1/training-snapshots/" + snapshotId + "/feedback", Map.class);
        assertThat(other.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void wrongAnswersAreReportedItemByItem() {
        Setup setup = createActivity("teach-wrong", true);
        TestApi.Session student = login(setup.studentOneLogin());
        String relationId = UUID.randomUUID().toString();
        api().put(student, "/api/v1/activities/" + setup.activityId() + "/attempts/me",
                Map.of("payload", Map.of("schemaVersion", "1.0",
                        "elements", List.of(
                                Map.of("segmentKey", "S1", "labelCode", "GF"),
                                Map.of("segmentKey", "S2", "labelCode", "SM"),
                                Map.of("segmentKey", "S3", "labelCode", "GM-L")),
                        "relationNodes", List.of(), "roots", List.of()),
                        "expectedRevision", 0), 0L, Map.class);
        ResponseEntity<Map> submitted = api().post(student,
                "/api/v1/activities/" + setup.activityId() + "/attempts/submit",
                Map.of("revision", 1, "operationId", UUID.randomUUID().toString()), Map.class);
        String snapshotId = String.valueOf(submitted.getBody().get("snapshotId"));
        List<Map<String, Object>> feedback = api().get(student,
                "/api/v1/training-snapshots/" + snapshotId + "/feedback", List.class).getBody();
        assertThat(feedback).hasSize(3);
        assertThat(feedback.stream().filter(f -> Boolean.TRUE.equals(f.get("correct"))).count())
                .isEqualTo(1);
        assertThat(feedback.stream().filter(f -> Boolean.FALSE.equals(f.get("correct"))).count())
                .isEqualTo(2);
    }

    @Test
    void teacherSummaryMarksUnsubmittedStudentsWithoutFabricatedScores() {
        Setup setup = createActivity("teach-summary", true);
        TestApi.Session student = login(setup.studentOneLogin());
        api().put(student, "/api/v1/activities/" + setup.activityId() + "/attempts/me",
                Map.of("payload", attemptPayload(setup.relationId(), "SF", true), "expectedRevision", 0),
                0L, Map.class);
        api().post(student, "/api/v1/activities/" + setup.activityId() + "/attempts/submit",
                Map.of("revision", 1, "operationId", UUID.randomUUID().toString()), Map.class);

        ResponseEntity<Map> summary = api().get(login(setup.teacherLogin()),
                "/api/v1/activities/" + setup.activityId() + "/summary", Map.class);
        assertThat(summary.getStatusCode().value()).isEqualTo(200);
        assertThat(summary.getBody().get("memberCount")).isEqualTo(2);
        assertThat(summary.getBody().get("submittedCount")).isEqualTo(1);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) summary.getBody().get("rows");
        Map<String, Object> missing = rows.stream()
                .filter(r -> "NOT_SUBMITTED".equals(r.get("state"))).findFirst().orElseThrow();
        assertThat(missing.get("correct")).isNull();
        assertThat(missing.get("comparable")).isNull();

        Map<String, Object> done = rows.stream()
                .filter(r -> "SUBMITTED".equals(r.get("state"))).findFirst().orElseThrow();
        assertThat(done.get("correct")).isEqualTo(3);
        assertThat(done.get("comparable")).isEqualTo(3);
    }

    @Test
    void otherTeacherCannotReadOrModifyActivity() {
        Setup setup = createActivity("teach-perm", true);
        String otherTeacher = uniqueLogin("other-teacher");
        fixtures.user(otherTeacher, "TEACHER");
        TestApi.Session other = login(otherTeacher);
        assertThat(api().get(other, "/api/v1/activities/" + setup.activityId(), Map.class)
                .getStatusCode().value()).isEqualTo(404);
        assertThat(api().get(other, "/api/v1/activities/" + setup.activityId() + "/summary", Map.class)
                .getStatusCode().value()).isEqualTo(403);
        assertThat(api().patch(other, "/api/v1/activities/" + setup.activityId() + "/members",
                Map.of("add", List.of()), Map.class).getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void nonMemberCannotAttemptActivity() {
        Setup setup = createActivity("teach-nonmember", false);
        String outsider = uniqueLogin("nonmember");
        fixtures.user(outsider, "STUDENT");
        ResponseEntity<Map> response = api().get(login(outsider),
                "/api/v1/activities/" + setup.activityId() + "/attempts/me", Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void attemptWithInvalidRelationIsRejected() {
        Setup setup = createActivity("teach-invalid", true);
        TestApi.Session student = login(setup.studentOneLogin());
        String r1 = UUID.randomUUID().toString();
        String r2 = UUID.randomUUID().toString();
        Map<String, Object> payload = Map.of("schemaVersion", "1.0",
                "elements", List.of(
                        Map.of("segmentKey", "S1", "labelCode", "SF"),
                        Map.of("segmentKey", "S2", "labelCode", "SM")),
                "relationNodes", List.of(
                        Map.of("id", r1, "kind", "S", "args", List.of(
                                Map.of("segmentKey", "S1"), Map.of("relationId", r2))),
                        Map.of("id", r2, "kind", "A", "args", List.of(
                                Map.of("segmentKey", "S2"), Map.of("relationId", r1)))),
                "roots", List.of(r1));
        ResponseEntity<Map> response = api().put(student,
                "/api/v1/activities/" + setup.activityId() + "/attempts/me",
                Map.of("payload", payload, "expectedRevision", 0), 0L, Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody().get("code")).isEqualTo("RELATION_INVALID");
    }
}
