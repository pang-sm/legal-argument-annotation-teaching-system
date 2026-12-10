package com.nju.lawarg;

import com.nju.lawarg.support.AbstractFlowIT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class TeachingHardeningIT extends AbstractFlowIT {
    private record Setup(UUID activity, UUID teacherId, UUID studentId, String teacher, String student) { }

    private Setup setup() {
        String teacher = uniqueLogin("hard-teacher"), student = uniqueLogin("hard-student");
        UUID teacherId = fixtures.user(teacher, "TEACHER");
        UUID studentId = fixtures.user(student, "STUDENT");
        UUID guideId = fixtures.guide(teacherId);
        var source = fixtures.document(teacherId, "教学文本", true);
        var response = api().post(login(teacher), "/api/v1/activities", Map.of(
                "name", "教学权限与并发", "scopeId", source.scopeId(), "guideVersionId", guideId,
                "segments", List.of(Map.of("key", "S1", "startCp", 0, "endCp", 4)),
                "memberIds", List.of(studentId)), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        return new Setup(UUID.fromString(response.getBody().get("id").toString()), teacherId, studentId,
                teacher, student);
    }

    @Test
    void teacherCannotExposeAnotherCreatorsPrivateScopeToLearners() {
        World world = world("private-teaching");
        String teacher = uniqueLogin("other-teacher");
        fixtures.user(teacher, "TEACHER");
        var response = api().post(login(teacher), "/api/v1/activities", Map.of(
                "name", "禁止泄漏", "scopeId", world.scopeId(), "guideVersionId", world.guideId(),
                "segments", List.of(Map.of("key", "S1", "startCp", 0, "endCp", world.reasonText().length()))), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(404);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TEACHER", "STUDENT"})
    void revokingRoleStopsTeachingAccess(String role) {
        Setup s = setup();
        var session = login("TEACHER".equals(role) ? s.teacher() : s.student());
        jdbc.update("update role_grant set revoked_at=now() where user_id=? and role_code=?",
                "TEACHER".equals(role) ? s.teacherId() : s.studentId(), role);
        String path = "TEACHER".equals(role) ? "/summary" : "/attempts/me";
        assertThat(api().get(session, "/api/v1/activities/" + s.activity() + path, Map.class)
                .getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void publishingAfterAnUngradedSubmissionCannotGiveItARetroactiveGrade() {
        Setup s = setup();
        String path = "/api/v1/activities/" + s.activity();
        var learner = login(s.student());
        var teacher = login(s.teacher());
        var payload = Map.of("schemaVersion", "1.0", "elements", List.of(), "relationNodes", List.of(), "roots", List.of());
        api().put(learner, path + "/attempts/me", Map.of("expectedRevision", 0, "payload", payload), 0L, Map.class);
        var submitted = api().post(learner, path + "/attempts/submit",
                Map.of("revision", 1, "operationId", UUID.randomUUID()), Map.class);
        assertThat(submitted.getStatusCode().value()).isEqualTo(200);

        var key = api().post(teacher, path + "/answer-keys", Map.of("items", List.of(
                Map.of("itemKey", "S1", "dimension", "ELEMENT_LABEL", "expectedValue", Map.of("labelCode", "SF"),
                        "guideSection", "§4.2"))), Map.class);
        api().post(teacher, path + "/answer-keys/" + key.getBody().get("id") + "/publish", Map.of(), Map.class);
        var result = api().get(learner, path + "/attempts/me", Map.class).getBody();
        assertThat(result).containsEntry("submitted", true);
        assertThat(result.get("answerVersion")).isNull();
        assertThat(result.get("answerKeyId")).isNull();
        assertThat(result.get("comparable")).isNull();
        assertThat(result.get("correct")).isNull();
        assertThat(api().get(learner, "/api/v1/training-snapshots/" + result.get("snapshotId") + "/feedback",
                List.class).getBody()).isEmpty();
        var summary = api().get(teacher, path + "/summary", Map.class).getBody();
        Map<?, ?> row = (Map<?, ?>) ((List<?>) summary.get("rows")).getFirst();
        assertThat(row.get("state")).isEqualTo("SUBMITTED");
        assertThat(row.get("answerVersion")).isNull();
        assertThat(row.get("correct")).isNull();
    }

    @Test
    void concurrentFirstSavesReturnOneSuccessAndOneRevisionConflict() throws Exception {
        Setup s = setup();
        var session = login(s.student());
        var body = Map.of("expectedRevision", 0, "payload", Map.of("schemaVersion", "1.0",
                "elements", List.of(Map.of("segmentKey", "S1", "labelCode", "SF")),
                "relationNodes", List.of(), "roots", List.of()));
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var calls = java.util.stream.IntStream.range(0, 2).mapToObj(i -> executor.submit(() -> {
                ready.countDown();
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                return api().put(session, "/api/v1/activities/" + s.activity() + "/attempts/me", body,
                        0L, Map.class).getStatusCode().value();
            })).toList();
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(List.of(calls.get(0).get(30, TimeUnit.SECONDS), calls.get(1).get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
            assertThat(jdbc.queryForObject("select count(*) from training_attempt where activity_id=?",
                    Integer.class, s.activity())).isEqualTo(1);
        }
    }
}
