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

    private String submitAnswers(TestApi.Session student, String activity, Setup setup, String label) {
        assertThat(api().put(student, activity + "/attempts/me",
                Map.of("payload", attemptPayload(setup.relationId(), label, true), "expectedRevision", 0),
                0L, Map.class).getStatusCode().value()).isEqualTo(200);
        var response = api().post(student, activity + "/attempts/submit",
                Map.of("revision", 1, "operationId", UUID.randomUUID()), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return "/api/v1/training-snapshots/" + response.getBody().get("snapshotId") + "/feedback";
    }

    @Test
    void feedbackAndSummaryUseTheSubmittedVersionAcrossPublicationAndMembershipChanges() {
        Setup setup = createActivity("versioned", true);
        String path = "/api/v1/activities/" + setup.activityId();
        var teacher = login(setup.teacherLogin());
        var first = login(setup.studentOneLogin());
        var second = login(setup.studentTwoLogin());
        String key1 = api().get(teacher, path + "/answer-keys/current", Map.class).getBody().get("id").toString();
        String firstFeedback = submitAnswers(first, path, setup, "GF");
        var items = List.of(
                Map.of("itemKey", "S1", "dimension", "ELEMENT_LABEL", "expectedValue", Map.of("labelCode", "GF"),
                        "guideSection", "§4.2", "enabled", true),
                Map.of("itemKey", "S2", "dimension", "ELEMENT_LABEL", "expectedValue", Map.of("labelCode", "SM"),
                        "guideSection", "§4.2", "enabled", false));
        String key2 = api().post(teacher, path + "/answer-keys", Map.of("items", items), Map.class)
                .getBody().get("id").toString();
        assertThat(api().get(teacher, path, Map.class).getBody().get("answerKeyId")).isEqualTo(key1);
        api().post(teacher, path + "/answer-keys/" + key2 + "/publish", Map.of(), Map.class);

        for (String resource : List.of("/api/v1/activities", path, path + "/attempts/me")) {
            var read = api().get(second, resource, String.class);
            assertThat(read.getBody()).doesNotContain("expectedValue", "canonicalKey", "§4.2", "labelCode\":\"GF");
            assertThat(read.getHeaders().getCacheControl()).contains("no-store");
        }
        assertThat(api().get(second, path + "/answer-keys/current", Map.class).getStatusCode().value()).isEqualTo(403);
        assertThat(api().get(second, path + "/summary", Map.class).getStatusCode().value()).isEqualTo(403);
        assertThat(api().get(second, firstFeedback, Map.class).getStatusCode().value()).isEqualTo(404);

        var firstResponse = api().get(first, firstFeedback, List.class);
        assertThat(firstResponse.getHeaders().getCacheControl()).contains("no-store");
        List<Map<String, Object>> feedback = firstResponse.getBody();
        var difference = feedback.stream().filter(f -> "S1".equals(f.get("itemKey"))).findFirst().orElseThrow();
        assertThat(difference).containsEntry("expected", "SF").containsEntry("actual", "GF")
                .containsEntry("correct", false).containsEntry("guideRef", "§4.2")
                .containsEntry("answerKeyId", key1).containsEntry("answerVersion", 1);
        assertThat(api().get(first, path + "/attempts/me", Map.class).getBody())
                .containsEntry("answerKeyId", key1).containsEntry("answerVersion", 1);

        String secondFeedback = submitAnswers(second, path, setup, "GF");
        List<Map<String, Object>> newer = api().get(second, secondFeedback, List.class).getBody();
        assertThat(newer).singleElement().satisfies(item -> assertThat(item).containsEntry("answerVersion", 2)
                .containsEntry("expected", "GF").containsEntry("correct", true));

        var summary = api().get(teacher, path + "/summary", Map.class).getBody();
        List<Map<String, Object>> rows = (List<Map<String, Object>>) summary.get("rows");
        var old = rows.stream().filter(r -> key1.equals(r.get("answerKeyId"))).findFirst().orElseThrow();
        assertThat(old).containsEntry("answerVersion", 1).containsEntry("correct", 2).containsEntry("comparable", 3);
        assertThat((List<?>) old.get("differences")).hasSize(1);
        var recent = rows.stream().filter(r -> key2.equals(r.get("answerKeyId"))).findFirst().orElseThrow();
        assertThat(recent).containsEntry("answerVersion", 2).containsEntry("correct", 1).containsEntry("comparable", 1);
        var firstId = old.get("learnerId");
        api().patch(teacher, path + "/members", Map.of("remove", List.of(firstId)), Map.class);
        summary = api().get(teacher, path + "/summary", Map.class).getBody();
        assertThat(summary).containsEntry("memberCount", 1).containsEntry("submittedCount", 1)
                .containsEntry("historicalSubmittedCount", 2);
        assertThat((List<?>) summary.get("formerRows")).hasSize(1);
        assertThat(api().get(first, firstFeedback, Map.class).getStatusCode().value()).isEqualTo(403);
        api().patch(teacher, path + "/members", Map.of("add", List.of(firstId)), Map.class);
        summary = api().get(teacher, path + "/summary", Map.class).getBody();
        assertThat(summary).containsEntry("memberCount", 2).containsEntry("historicalSubmittedCount", 2);
        assertThat((List<?>) summary.get("formerRows")).isEmpty();
    }

    @Test
    void publishedAnswersCannotBeAlteredInPlace() {
        Setup setup = createActivity("frozen", true);
        var key = jdbc.queryForObject("select answer_key_id from teaching_activity where id=?", UUID.class,
                setup.activityId());
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                jdbc.update("update answer_item set guide_section='changed' where answer_key_id=?", key))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                jdbc.update("update answer_key_version set version_no=27 where id=?", key))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                jdbc.update("insert into answer_item(id,answer_key_id,item_key,dimension,expected_value,"
                        + "guide_section,enabled) values (?,?, 'extra','ELEMENT_LABEL','{}','',true)",
                        UUID.randomUUID(), key))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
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
