package com.nju.lawarg;

import com.nju.lawarg.support.AbstractFlowIT;
import com.nju.lawarg.support.TestApi;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TeachingIT extends AbstractFlowIT {

    private record Setup(String teacherLogin, String studentOneLogin, String studentTwoLogin,
                         UUID activityId, UUID segmentation, String relationId) {
    }

    private Setup createActivity(String prefix, boolean withMembers) {
        String teacher = uniqueLogin(prefix + "-teacher");
        String studentOne = uniqueLogin(prefix + "-student1");
        String studentTwo = uniqueLogin(prefix + "-student2");
        fixtures.user(teacher, "TEACHER");
        UUID studentOneId = fixtures.user(studentOne, "STUDENT");
        UUID studentTwoId = fixtures.user(studentTwo, "STUDENT");
        UUID creatorId = fixtures.user(uniqueLogin(prefix + "-creator"), "CREATOR");
        UUID guideId = fixtures.guide(creatorId);
        var document = fixtures.document(creatorId, "丙".repeat(60), true);

        TestApi.Session teacherSession = login(teacher);
        var demo = publishTeachingDemo(creatorId, document.scopeId(), guideId, document.text(), spans(20, 40, 60));
        UUID activityId = teachingActivity(teacherSession, prefix + " 教学活动", demo,
                withMembers ? List.of(studentOneId, studentTwoId) : List.of());
        String path = "/api/v1/activities/" + activityId;

        String relationId = UUID.randomUUID().toString();
        List<Map<String, Object>> items = List.of(
                Map.of("itemKey", "S1", "dimension", "ELEMENT_LABEL",
                        "expectedValue", Map.of("labelCode", "SF"), "guideSection", "§4.2", "enabled", true),
                Map.of("itemKey", "S2", "dimension", "ELEMENT_LABEL",
                        "expectedValue", Map.of("labelCode", "SM"), "guideSection", "§4.2", "enabled", true),
                Map.of("itemKey", "REL", "dimension", "RELATION_KEY",
                        "expectedValue", Map.of("canonicalKey", "S(P:S1,P:S2)"),
                        "guideSection", "§5.1.1", "enabled", true));
        var key = teachingActivityWrite(teacherSession, path, "/answer-keys", HttpMethod.POST,
                Map.of("items", items, "publish", true));
        assertThat(key.getStatusCode().value()).as(String.valueOf(key.getBody())).isEqualTo(201);
        return new Setup(teacher, studentOne, studentTwo, activityId, demo.segmentation(), relationId);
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
                Map.of("payload", attemptPayload(setup.relationId(), "SF", true), "segVersionId", setup.segmentation()),
                0L, Map.class);
        assertThat(saved.getStatusCode().value()).as(String.valueOf(saved.getBody())).isEqualTo(200);
        assertThat(saved.getBody().get("submitted")).isEqualTo(false);
        assertThat(saved.getBody().get("snapshotId")).isNull();

        ResponseEntity<Map> submitted = api().postWrite(student,
                "/api/v1/activities/" + setup.activityId() + "/attempts/submit",
                Map.of("segVersionId", setup.segmentation()), 1L, Map.class);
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
    void refusesUnanswerableItemsAtCreationAndAgainForLegacyDrafts() {
        Setup setup = createActivity("answerability", true);
        String path = "/api/v1/activities/" + setup.activityId();
        var teacher = login(setup.teacherLogin());
        Object original = api().get(teacher, path, Map.class).getBody().get("answerKeyId");
        List<Map<String, Object>> invalid = List.of(
                Map.of("itemKey", "boundary", "dimension", "BOUNDARY", "expectedValue", Map.of()),
                Map.of("itemKey", "nested", "dimension", "RELATION_KEY",
                        "expectedValue", Map.of("canonicalKey", "S(P:S1,J(P:S2,P:S3))")),
                Map.of("itemKey", "direction", "dimension", "RELATION_DIRECTION",
                        "expectedValue", Map.of("canonicalKey", "A(P:S1,P:S999)")),
                Map.of("itemKey", "members", "dimension", "RELATION_MEMBER",
                        "expectedValue", Map.of("kind", "J", "members", "P:S1,S(P:S2,P:S3)")),
                Map.of("itemKey", "S999", "dimension", "ELEMENT_LABEL",
                        "expectedValue", Map.of("labelCode", "SF")),
                Map.of("itemKey", "S1", "dimension", "ELEMENT_LABEL",
                        "expectedValue", Map.of("labelCode", "UNKNOWN")),
                Map.of("itemKey", "unknown", "dimension", "CUSTOM", "expectedValue", Map.of()));
        for (var item : invalid) {
            var response = teachingActivityWrite(teacher, path, "/answer-keys", HttpMethod.POST, Map.of("items", List.of(item)));
            assertThat(response.getStatusCode().value()).as("题目 %s", item).isEqualTo(422);
            assertThat(response.getBody()).containsEntry("code", "UNANSWERABLE_ITEM");
            assertThat(response.getBody().get("details").toString()).contains(item.get("itemKey").toString());
        }
        assertThat(jdbc.queryForObject("select count(*) from answer_key_version where activity_id=?",
                Integer.class, setup.activityId())).isEqualTo(1);
        UUID legacyDraft = legacyKey(setup.activityId(), "DRAFT", List.of(
                new LegacyItem("boundary", "BOUNDARY", "{}")));
        var published = teachingActivityWrite(teacher, path, "/answer-keys/" + legacyDraft + "/publish", HttpMethod.POST, Map.of());
        assertThat(published.getStatusCode().value()).isEqualTo(422);
        assertThat(published.getBody()).containsEntry("code", "UNANSWERABLE_ITEM");
        assertThat(api().get(teacher, path, Map.class).getBody()).containsEntry("answerKeyId", original);
        assertThat(jdbc.queryForObject("select state from answer_key_version where id=?", String.class, legacyDraft))
                .isEqualTo("DRAFT");
    }

    @Test
    @SuppressWarnings("unchecked")
    void missingAnswerIsIncorrectWhileUnconfiguredItemsStayOutOfTheDenominator() {
        Setup setup = createActivity("missing-answer", true);
        String path = "/api/v1/activities/" + setup.activityId();
        var student = login(setup.studentOneLogin());
        var input = Map.of("schemaVersion", "1.0", "elements", List.of(Map.of("segmentKey", "S1", "labelCode", "SF")),
                "relationNodes", List.of(), "roots", List.of());
        var saved = api().put(student, path + "/attempts/me", Map.of("payload", input, "segVersionId", setup.segmentation()), 0L, Map.class);
        assertThat(saved.getStatusCode().value()).isEqualTo(200);
        var submitted = api().postWrite(student, path + "/attempts/submit",
                Map.of("segVersionId", setup.segmentation()), 1L, Map.class);
        assertThat(submitted.getStatusCode().value()).isEqualTo(200);

        List<Map<String, Object>> feedback = api().get(student,
                "/api/v1/training-snapshots/" + submitted.getBody().get("snapshotId") + "/feedback", List.class).getBody();
        assertThat(feedback).hasSize(3).noneMatch(item -> "S3".equals(item.get("itemKey")));
        assertThat(feedback.stream().filter(item -> "S1".equals(item.get("itemKey"))).findFirst()).hasValueSatisfying(
                item -> assertThat(item).containsEntry("answerStatus", "ANSWERED").containsEntry("correct", true));
        assertThat(feedback.stream().filter(item -> !"S1".equals(item.get("itemKey")))).allSatisfy(
                item -> assertThat(item).containsEntry("answerStatus", "NOT_ANSWERED").containsEntry("correct", false));
        var summary = api().get(login(setup.teacherLogin()), path + "/summary", Map.class).getBody();
        var learner = ((List<Map<String, Object>>) summary.get("rows")).stream()
                .filter(row -> "SUBMITTED".equals(row.get("state"))).findFirst().orElseThrow();
        assertThat(learner).containsEntry("configured", 3).containsEntry("answerable", 3).containsEntry("answered", 1)
                .containsEntry("comparable", 3).containsEntry("correct", 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void historicalUnanswerableItemsStayVisibleWithoutChangingRecordedFeedback() {
        Setup setup = createActivity("historical-answer", true);
        UUID oldKey = legacyKey(setup.activityId(), "PUBLISHED", List.of(
                new LegacyItem("boundary", "BOUNDARY", "{}"),
                new LegacyItem("nested", "RELATION_KEY", "{\"canonicalKey\":\"S(P:S1,J(P:S2,P:S3))\"}"),
                new LegacyItem("S1", "ELEMENT_LABEL", "{\"labelCode\":\"SF\"}")));
        jdbc.update("update teaching_activity set answer_key_id=? where id=?", oldKey, setup.activityId());
        UUID studentId = jdbc.queryForObject("select id from user_account where login_name=?", UUID.class, setup.studentOneLogin());
        UUID attempt = UUID.randomUUID(), snapshot = UUID.randomUUID();
        String payload = "{\"schemaVersion\":\"1.0\",\"elements\":[{\"segmentKey\":\"S1\",\"labelCode\":\"SF\"}],\"relationNodes\":[],\"roots\":[]}";
        jdbc.update("""
                insert into training_attempt(id,activity_id,learner_id,payload,revision,state)
                values (?,?,?,?::jsonb,1,'SUBMITTED')
                """, attempt, setup.activityId(), studentId, payload);
        jdbc.update("""
                insert into training_snapshot(id,attempt_id,answer_key_id,payload,content_hash)
                values (?,?,?,?::jsonb,?)
                """, snapshot, attempt, oldKey, payload, "c".repeat(64));
        jdbc.update("""
                insert into training_feedback(id,training_snapshot_id,answer_item_id,actual_value,is_correct,difference,guide_ref)
                select gen_random_uuid(),?,i.id,jsonb_build_object('actual', case when i.item_key='S1' then 'SF' else '（未建立该关系）' end),
                    i.item_key='S1','历史反馈','' from answer_item i where i.answer_key_id=? and i.item_key in ('nested','S1')
                """, snapshot, oldKey);

        String path = "/api/v1/activities/" + setup.activityId();
        var student = login(setup.studentOneLogin());
        List<Map<String, Object>> feedback = api().get(student,
                "/api/v1/training-snapshots/" + snapshot + "/feedback", List.class).getBody();
        assertThat(feedback).hasSize(3);
        assertThat(feedback.stream().filter(item -> !"S1".equals(item.get("itemKey")))).allSatisfy(
                item -> assertThat(item).containsEntry("answerStatus", "UNANSWERABLE").doesNotContainEntry("correct", false));
        var answer = api().get(student, path + "/attempts/me", Map.class).getBody();
        assertThat(answer).containsEntry("answerVersion", 2).containsEntry("comparable", 1).containsEntry("correct", 1);
        assertThat((Map<String, Object>) answer.get("historicalScore")).containsEntry("correct", 1).containsEntry("comparable", 2);
        assertThat(jdbc.queryForObject("select count(*) from training_feedback where training_snapshot_id=?",
                Integer.class, snapshot)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                select f.is_correct from training_feedback f join answer_item i on i.id=f.answer_item_id
                where f.training_snapshot_id=? and i.item_key='nested'
                """, Boolean.class, snapshot)).isFalse();
    }

    private record LegacyItem(String key, String dimension, String value) {}

    private UUID legacyKey(UUID activity, String state, List<LegacyItem> items) {
        UUID key = UUID.randomUUID();
        jdbc.update("""
                insert into answer_key_version(id,activity_id,version_no,guide_version_id,state,confirmed_by)
                select ?,id,2,guide_version_id,'DRAFT',teacher_id from teaching_activity where id=?
                """, key, activity);
        for (var item : items) {
            jdbc.update("""
                    insert into answer_item(id,answer_key_id,item_key,dimension,expected_value,guide_section,enabled)
                    values (gen_random_uuid(),?,?,?,?::jsonb,'',true)
                    """, key, item.key(), item.dimension(), item.value());
        }
        if ("PUBLISHED".equals(state)) {
            jdbc.update("update answer_key_version set state='PUBLISHED' where id=?", key);
        }
        return key;
    }


    @Test
    void teacherPreviewDoesNotGrantWriteAccessOrCountNonMembers() {
        Setup setup = createActivity("teacher-preview", true);
        var teacher = login(setup.teacherLogin());
        String activity = "/api/v1/activities/" + setup.activityId();
        String ownAttempt = activity + "/attempts/me";

        assertThat(api().get(teacher, ownAttempt, Map.class).getStatusCode().value()).isEqualTo(200);
        assertThat(api().put(teacher, ownAttempt,
                Map.of("payload", attemptPayload(setup.relationId(), "SF", true), "segVersionId", setup.segmentation()),
                0L, Map.class).getStatusCode().value()).isEqualTo(403);
        assertThat(api().postWrite(teacher, activity + "/attempts/submit",
                Map.of("segVersionId", setup.segmentation()), 0L, Map.class).getStatusCode().value()).isEqualTo(403);
        assertThat(jdbc.queryForObject("select count(*) from training_attempt where activity_id=?", Integer.class,
                setup.activityId())).isZero();

        UUID teacherId = UUID.fromString(teacher.userId());
        var document = fixtures.document(teacherId, "历史文本", true);
        UUID archived = legacyActivity("历史预览", teacherId, document.scopeId(), fixtures.guide(teacherId),
                document.text(), List.of(Map.of("key", "S1", "startCp", 0, "endCp", 4)),
                List.of(UUID.fromString(login(setup.studentOneLogin()).userId()),
                        UUID.fromString(login(setup.studentTwoLogin()).userId())));
        jdbc.update("""
                insert into training_attempt(id,activity_id,learner_id,payload,revision,state)
                values (?,?,?,'{}',1,'SUBMITTED')
                """, UUID.randomUUID(), archived, teacherId);
        String archivedPath = "/api/v1/activities/" + archived;
        assertThat(api().get(teacher, archivedPath + "/summary", Map.class).getBody())
                .containsEntry("memberCount", 2).containsEntry("submittedCount", 0)
                .containsEntry("historicalSubmittedCount", 0);
        assertThat(api().get(teacher, archivedPath, Map.class).getBody()).containsEntry("submittedCount", 0);
    }

    @Test
    void teacherNotesOnlyAcceptExistingFeedbackFromTheirActivity() {
        Setup own = createActivity("own-note", true);
        Setup other = createActivity("other-note", true);
        var owner = login(own.teacherLogin());
        String ownPath = "/api/v1/activities/" + own.activityId();
        String otherPath = "/api/v1/activities/" + other.activityId();
        String ownFeedbackPath = submitAnswers(login(own.studentOneLogin()), ownPath, own, "SF");
        submitAnswers(login(other.studentOneLogin()), otherPath, other, "SF");
        assertThat(api().get(owner, ownFeedbackPath, List.class).getStatusCode().value()).isEqualTo(200);
        UUID ownFeedback = firstFeedbackId(own.activityId());
        UUID foreignFeedback = firstFeedbackId(other.activityId());

        var ownNote = Map.of("kind", "DIFFICULT_ITEM", "content", "核对本人活动的反馈",
                "sourceFeedbackIds", List.of(ownFeedback));
        UUID noteKey = UUID.randomUUID();
        var saved = idempotentPost(owner, ownPath + "/notes", ownNote, noteKey, Map.class);
        assertThat(saved.getStatusCode().value()).isEqualTo(201);
        assertThat(idempotentPost(owner, ownPath + "/notes", ownNote, noteKey, Map.class).getBody())
                .isEqualTo(saved.getBody());
        assertThat(jdbc.queryForObject("select source_feedback_ids::text from teaching_note where id=?", String.class,
                UUID.fromString(saved.getBody().get("id").toString()))).contains(ownFeedback.toString());

        for (String invalid : List.of(foreignFeedback.toString(), UUID.randomUUID().toString(), "invalid-id")) {
            var rejected = idempotentPost(owner, ownPath + "/notes",
                    Map.of("kind", "CALIBRATION_SUGGESTION", "content", "待校准",
                            "sourceFeedbackIds", List.of(ownFeedback.toString(), invalid)), UUID.randomUUID(), Map.class);
            assertThat(rejected.getStatusCode().value()).isEqualTo(422);
            assertThat(rejected.getBody()).containsEntry("code", "INVALID_NOTE_FEEDBACK_SOURCE");
        }
        var notes = (List<?>) api().get(owner, ownPath + "/notes", Map.class).getBody().get("items");
        assertThat(notes).hasSize(1);
        assertThat(((Map<?, ?>) notes.getFirst()).get("sourceFeedbackIds")).isEqualTo(List.of(ownFeedback.toString()));
        assertThat(api().get(owner, ownFeedbackPath, List.class).getBody().stream()
                .anyMatch(row -> ownFeedback.toString().equals(((Map<?, ?>) row).get("feedbackId")))).isTrue();
    }

    private UUID firstFeedbackId(UUID activityId) {
        return jdbc.queryForObject("""
                select f.id from training_feedback f
                join training_snapshot s on s.id=f.training_snapshot_id
                join training_attempt a on a.id=s.attempt_id
                where a.activity_id=? order by f.id limit 1
                """, UUID.class, activityId);
    }


    private String submitAnswers(TestApi.Session student, String activity, Setup setup, String label) {
        assertThat(api().put(student, activity + "/attempts/me",
                Map.of("payload", attemptPayload(setup.relationId(), label, true), "segVersionId", setup.segmentation()),
                0L, Map.class).getStatusCode().value()).isEqualTo(200);
        var response = api().postWrite(student, activity + "/attempts/submit",
                Map.of("segVersionId", setup.segmentation()), 1L, Map.class);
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
        String key2 = teachingActivityWrite(teacher, path, "/answer-keys", HttpMethod.POST, Map.of("items", items))
                .getBody().get("id").toString();
        assertThat(api().get(teacher, path, Map.class).getBody().get("answerKeyId")).isEqualTo(key1);
        assertThat(teachingActivityWrite(teacher, path, "/answer-keys/" + key2 + "/publish", HttpMethod.POST, Map.of())
                .getStatusCode().value()).isEqualTo(200);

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
        assertThat(teachingActivityWrite(teacher, path, "/members", HttpMethod.PATCH, Map.of("remove", List.of(firstId)))
                .getStatusCode().value()).isEqualTo(200);
        summary = api().get(teacher, path + "/summary", Map.class).getBody();
        assertThat(summary).containsEntry("memberCount", 1).containsEntry("submittedCount", 1)
                .containsEntry("historicalSubmittedCount", 2);
        assertThat((List<?>) summary.get("formerRows")).hasSize(1);
        assertThat(api().get(first, firstFeedback, Map.class).getStatusCode().value()).isEqualTo(403);
        assertThat(teachingActivityWrite(teacher, path, "/members", HttpMethod.PATCH, Map.of("add", List.of(firstId)))
                .getStatusCode().value()).isEqualTo(200);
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
                        "segVersionId", setup.segmentation()), 0L, Map.class);
        ResponseEntity<Map> submitted = api().postWrite(student,
                "/api/v1/activities/" + setup.activityId() + "/attempts/submit",
                Map.of("segVersionId", setup.segmentation()), 1L, Map.class);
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
                Map.of("payload", attemptPayload(setup.relationId(), "SF", true), "segVersionId", setup.segmentation()),
                0L, Map.class);
        assertThat(api().postWrite(student, "/api/v1/activities/" + setup.activityId() + "/attempts/submit",
                Map.of("segVersionId", setup.segmentation()), 1L, Map.class).getStatusCode().value()).isEqualTo(200);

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
    void archivedLegacyActivityPreservesReadsAndRejectsEveryWritePath() {
        String teacherLogin = uniqueLogin("archive-teacher"), learnerLogin = uniqueLogin("archive-learner");
        UUID teacherId = fixtures.user(teacherLogin, "TEACHER");
        UUID learnerId = fixtures.user(learnerLogin, "STUDENT");
        UUID guide = fixtures.guide(teacherId);
        var document = fixtures.document(teacherId, "历史作答", true);
        UUID id = legacyActivity("历史活动", teacherId, document.scopeId(), guide, document.text(),
                List.of(Map.of("key", "S1", "startCp", 0, "endCp", 4)), List.of(learnerId));
        UUID answerKey = legacyKey(id, "PUBLISHED", List.of(
                new LegacyItem("S1", "ELEMENT_LABEL", "{\"labelCode\":\"SF\"}")));
        jdbc.update("update teaching_activity set answer_key_id=? where id=?", answerKey, id);
        UUID attempt = UUID.randomUUID(), snapshot = UUID.randomUUID();
        String payload = "{\"schemaVersion\":\"1.0\",\"elements\":[],\"relationNodes\":[],\"roots\":[]}";
        jdbc.update("""
                insert into training_attempt(id,activity_id,learner_id,payload,revision,state)
                values (?,?,?,?::jsonb,4,'SUBMITTED')
                """, attempt, id, learnerId, payload);
        jdbc.update("""
                insert into training_snapshot(id,attempt_id,answer_key_id,payload,content_hash)
                values (?,?,?,?::jsonb,?)
                """, snapshot, attempt, answerKey, payload, "d".repeat(64));
        jdbc.update("""
                insert into training_feedback(id,training_snapshot_id,answer_item_id,actual_value,is_correct,difference,guide_ref)
                select gen_random_uuid(),?,i.id,'{"actual":""}',false,'历史反馈','§4.2'
                from answer_item i where i.answer_key_id=?
                """, snapshot, answerKey);
        UUID note = UUID.randomUUID();
        jdbc.update("""
                insert into teaching_note(id,activity_id,issue_id,source_feedback_ids,note_kind,content,
                    created_by,revised_by,version_no,revised_at)
                values (?,?,?,'[]','DIFFICULT_ITEM','历史笔记',?,?,1,now())
                """, note, id, note, teacherId, teacherId);

        var teacher = login(teacherLogin);
        var learner = login(learnerLogin);
        String path = "/api/v1/activities/" + id;
        assertThat(api().get(teacher, path, Map.class).getBody())
                .containsEntry("state", "CLOSED").doesNotContainKey("demoFinalSnapshotId")
                .containsEntry("memberCount", 1);
        assertThat(api().get(learner, path + "/attempts/me", Map.class).getBody())
                .containsEntry("revision", "4").containsEntry("snapshotId", snapshot.toString());
        assertThat(api().get(teacher, path + "/answer-keys/current", Map.class).getBody())
                .containsEntry("id", answerKey.toString());
        assertThat(api().get(teacher, path + "/summary", Map.class).getBody()).containsEntry("submittedCount", 1);
        assertThat(api().get(teacher, path + "/notes/" + note + "/versions", String.class).getBody()).contains("历史笔记");
        var feedback = api().get(learner, "/api/v1/training-snapshots/" + snapshot + "/feedback", List.class).getBody();
        assertThat(feedback).hasSize(1);
        assertThat(api().get(learner, path + "/demo", Map.class).getStatusCode().value()).isEqualTo(404);

        assertThat(api().patch(teacher, path + "/members", Map.of("remove", List.of(learnerId)), Map.class)
                .getStatusCode().value()).isEqualTo(428);
        assertArchived(teachingActivityWrite(teacher, path, "/members", HttpMethod.PATCH, Map.of("remove", List.of(learnerId))));
        for (String suffix : List.of("/close", "/answer-keys", "/answer-keys/" + answerKey + "/publish")) {
            assertArchived(teachingActivityWrite(teacher, path, suffix, HttpMethod.POST, Map.of()));
        }
        assertArchived(idempotentPost(teacher, path + "/notes",
                Map.of("kind", "DIFFICULT_ITEM", "content", "禁止写入"), UUID.randomUUID(), Map.class));
        assertArchived(api().postWrite(teacher, path + "/notes/" + note + "/versions",
                Map.of("content", "禁止写入"), 1L, Map.class));
        assertThat(api().put(learner, path + "/attempts/me", Map.of("expectedRevision", 4), null, Map.class)
                .getStatusCode().value()).isEqualTo(428);
        assertArchived(api().put(learner, path + "/attempts/me", Map.of(), 4L, Map.class));
        assertArchived(api().postWrite(learner, path + "/attempts/submit", Map.of(), 4L, Map.class));
        assertArchived(api().postWrite(learner, path + "/attempts/me/restart", Map.of(), 4L, Map.class));
        assertThat(api().get(learner, "/api/v1/training-snapshots/" + snapshot + "/feedback", List.class).getBody())
                .isEqualTo(feedback);
    }

    private void assertArchived(ResponseEntity<Map> response) {
        assertThat(response.getStatusCode().value()).as("%s", response.getBody()).isEqualTo(409);
        assertThat(response.getBody()).containsEntry("code", "ACTIVITY_CLOSED");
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
                Map.of("payload", payload, "segVersionId", setup.segmentation()), 0L, Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody().get("code")).isEqualTo("RELATION_INVALID");
    }
}
