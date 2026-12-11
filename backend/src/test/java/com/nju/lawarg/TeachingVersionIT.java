package com.nju.lawarg;

import com.nju.lawarg.support.TestApi;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TeachingVersionIT extends SupportFlows {
    private record Source(TestApi.Session teacher, String reviewer, String annotator,
                          UUID task, UUID scope, UUID guide, UUID segmentation, UUID snapshot) {
        Map<String, Object> activity(List<UUID> learners) {
            return Map.of("name", "固定示范版本测试", "demoTaskId", task,
                    "scopeId", scope, "guideVersionId", guide, "standardSegVersionId", segmentation,
                    "demoFinalSnapshotId", snapshot, "memberIds", learners);
        }
    }

    private record Learner(UUID id, TestApi.Session session) {}

    @Test
    void repeatedAttemptsFreezePreviousAnswersAndOnlyOneDraftCanStart() throws Exception {
        Source demo = publishedDemo();
        Learner learner = learner(), peer = learner();
        String path = createActivity(demo, List.of(learner.id(), peer.id()));
        String answer1 = publish(demo, path, "SF");
        save(learner, path, demo.segmentation(), "SF");
        UUID originalKey = UUID.randomUUID();
        String snapshot1 = submit(learner, path, demo.segmentation(), originalKey).getBody().get("snapshotId").toString();
        String snapshotPath = "/api/v1/training-snapshots/" + snapshot1;
        var oldFeedback = feedback(learner, snapshot1);
        String answer2 = publish(demo, path, "GF");
        String restart = path + "/attempts/me/restart";
        UUID restartKey = UUID.randomUUID();
        try (var pool = Executors.newFixedThreadPool(2)) {
            CountDownLatch go = new CountDownLatch(1);
            var requests = List.of(restartKey, UUID.randomUUID()).stream().map(key -> pool.submit(() -> {
                assertThat(go.await(10, TimeUnit.SECONDS)).isTrue();
                return conditionalPost(learner.session(), restart, Map.of(), 2, key);
            })).toList();
            go.countDown();
            var first = requests.get(0).get(20, TimeUnit.SECONDS);
            var second = requests.get(1).get(20, TimeUnit.SECONDS);
            assertThat(List.of(first.getStatusCode().value(), second.getStatusCode().value()))
                    .containsExactlyInAnyOrder(201, 412);
            if (first.getStatusCode().value() == 201) {
                assertThat(conditionalPost(learner.session(), restart, Map.of(), 2, restartKey).getBody())
                        .isEqualTo(first.getBody());
            }
        }
        var fresh = api().get(learner.session(), path + "/attempts/me", Map.class);
        assertThat(fresh.getBody()).containsEntry("state", "DRAFT").containsEntry("attemptNo", 2)
                .containsEntry("elements", List.of()).doesNotContainKey("answerKeyId");
        assertThat(fresh.getHeaders().getETag()).isEqualTo("\"3\"");
        assertThat(api().get(demo.teacher(), path + "/summary", Map.class).getBody())
                .containsEntry("submittedCount", 1).containsEntry("historicalSubmittedCount", 1);
        assertThat(api().get(peer.session(), snapshotPath, Map.class).getStatusCode().value()).isEqualTo(404);
        assertThat(api().get(learner.session(), snapshotPath, Map.class).getBody())
                .containsEntry("answerKeyId", answer1).containsEntry("correct", 1);
        assertThat(api().put(learner.session(), path + "/attempts/me",
                Map.of("payload", payload("GF"), "segVersionId", demo.segmentation()), 2L, Map.class)
                .getStatusCode().value()).isEqualTo(412);
        assertThat(submit(learner, path, demo.segmentation(), originalKey).getBody())
                .containsEntry("snapshotId", snapshot1);
        assertThat(api().put(learner.session(), path + "/attempts/me",
                Map.of("payload", payload("GF"), "segVersionId", demo.segmentation()), 3L, Map.class)
                .getStatusCode().value()).isEqualTo(200);
        var second = conditionalPost(learner.session(), path + "/attempts/submit",
                Map.of("segVersionId", demo.segmentation()), 4, UUID.randomUUID());
        assertThat(second.getStatusCode().value()).isEqualTo(200);
        assertThat(feedback(learner, second.getBody().get("snapshotId").toString()).getFirst())
                .containsEntry("answerKeyId", answer2).containsEntry("expected", "GF").containsEntry("correct", true);
        assertThat(feedback(learner, snapshot1)).isEqualTo(oldFeedback);
        assertThat((List<?>) api().get(learner.session(), path + "/attempts/me", Map.class).getBody().get("history"))
                .hasSize(2);
        var activity = api().get(demo.teacher(), path, Map.class).getBody();
        var closed = conditionalPost(demo.teacher(), path + "/close", Map.of(),
                ((Number) activity.get("revision")).longValue(), UUID.randomUUID());
        assertThat(closed.getStatusCode().value()).isEqualTo(200);
        assertThat(conditionalPost(learner.session(), restart, Map.of(), 5, UUID.randomUUID()).getBody())
                .containsEntry("code", "ACTIVITY_CLOSED");
        assertThat(feedback(learner, snapshot1)).isEqualTo(oldFeedback);
        jdbc.update("update role_grant set revoked_at=now() where user_id=? and role_code='STUDENT'", learner.id());
        assertThat(api().get(learner.session(), snapshotPath, Map.class).getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void noteVersionsAreImmutableAndUseTheCurrentRevisionAndRealFeedback() {
        Source demo = publishedDemo();
        Learner learner = learner();
        String path = createActivity(demo, List.of(learner.id()));
        publish(demo, path, "SF");
        save(learner, path, demo.segmentation(), "GF");
        String snapshot = submit(learner, path, demo.segmentation(), UUID.randomUUID()).getBody().get("snapshotId").toString();
        String feedbackId = feedback(learner, snapshot).getFirst().get("feedbackId").toString();
        var first = idempotentPost(demo.teacher(), path + "/notes", Map.of("kind", "DIFFICULT_ITEM",
                "content", "记录分歧", "sourceFeedbackIds", List.of(feedbackId)), UUID.randomUUID(), Map.class);
        assertThat(first.getStatusCode().value()).isEqualTo(201);
        String noteId = first.getBody().get("id").toString();
        String versions = path + "/notes/" + noteId + "/versions";
        UUID revisionKey = UUID.randomUUID();
        var input = Map.of("content", "修订后的处理建议", "sourceFeedbackIds", List.of(feedbackId));
        var revised = conditionalPost(demo.teacher(), versions, input, 1, revisionKey);
        assertThat(revised.getStatusCode().value()).as("%s", revised.getBody()).isEqualTo(201);
        assertThat(revised.getBody()).containsEntry("issueId", noteId).containsEntry("version", 2)
                .containsEntry("previousRevisionId", noteId).containsEntry("createdBy", demo.teacher().userId())
                .containsEntry("revisedBy", demo.teacher().userId());
        assertThat(conditionalPost(demo.teacher(), versions, input, 1, revisionKey).getBody()).isEqualTo(revised.getBody());
        assertThat(conditionalPost(demo.teacher(), versions, input, 1, UUID.randomUUID()).getStatusCode().value())
                .isEqualTo(412);
        assertThat(api().get(learner.session(), versions, Map.class).getStatusCode().value()).isEqualTo(403);
        var latest = api().get(demo.teacher(), path + "/notes?noteKind=DIFFICULT_ITEM&page=1&pageSize=1", Map.class);
        assertThat(latest.getBody()).containsEntry("total", 1).containsEntry("pageSize", 1);
        var currentNotes = (List<?>) latest.getBody().get("items");
        assertThat(currentNotes).hasSize(1);
        assertThat(((Map<?, ?>) currentNotes.getFirst()).get("version")).isEqualTo(2);
        var history = api().get(demo.teacher(), versions, List.class);
        assertThat(history.getBody()).hasSize(2);
        assertThat(((Map<?, ?>) history.getBody().getLast()).get("content")).isEqualTo("记录分歧");
        assertThatThrownBy(() -> jdbc.update("update teaching_note set content='overwritten' where id=?",
                UUID.fromString(noteId))).isInstanceOf(DataIntegrityViolationException.class);
    }

    private ResponseEntity<Map> conditionalPost(TestApi.Session actor, String path, Object body,
                                                 long revision, UUID key) {
        var headers = api().headers(actor, true);
        headers.set("If-Match", "\"" + revision + "\"");
        headers.set("Idempotency-Key", key.toString());
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    @Test
    void oldDemoPlanAndFeedbackStayPinnedWhenDemoIsRecutAndStudentsSubmitTogether() throws Exception {
        Source demo = publishedDemo();
        Learner first = learner(), second = learner(), third = learner();
        String path = createActivity(demo, List.of(first.id(), second.id(), third.id()));
        var key1 = publish(demo, path, "SF");
        save(first, path, demo.segmentation(), "SF");
        String snapshot1 = submit(first, path, demo.segmentation(), UUID.randomUUID()).getBody().get("snapshotId").toString();
        List<?> oldFeedback = feedback(first, snapshot1);
        assertThat(oldFeedback).hasSize(1);

        List<Map<String, Object>> proposalSpans = spans(10, 30, 60);
        var proposed = saveProposal(demo.annotator(), demo.task(), proposalSpans, 0);
        long revision = ((Number) proposed.get("revision")).longValue();
        assertThat(submitProposal(demo.annotator(), demo.task(), revision).getStatusCode().value()).isEqualTo(200);
        var recut = confirmUnified(login(demo.reviewer()), demo.task(), List.of(proposed.get("segVersionId").toString()),
                proposalSpans, UUID.randomUUID());
        assertThat(recut.getStatusCode().value()).as("%s", recut.getBody()).isEqualTo(200);
        UUID newSeg = UUID.fromString(recut.getBody().get("unifiedId").toString());

        var historical = api().get(demo.teacher(), path, Map.class).getBody();
        assertThat(historical).containsEntry("standardSegVersionId", demo.segmentation().toString())
                .containsEntry("demoFinalSnapshotId", demo.snapshot().toString());
        assertThat(((Map<?, ?>) ((List<?>) historical.get("segments")).getFirst()).get("endCp")).isEqualTo(20);
        var originalDemo = api().get(first.session(), path + "/demo", Map.class);
        assertThat(originalDemo.getStatusCode().value()).isEqualTo(200);
        assertThat(originalDemo.getBody()).containsEntry("snapshotId", demo.snapshot().toString());
        assertThat(((Map<?, ?>) ((List<?>) originalDemo.getBody().get("segments")).getFirst()).get("endCp"))
                .isEqualTo(20);
        assertThat(api().get(learner().session(), path + "/demo", Map.class).getStatusCode().value()).isEqualTo(404);
        var oldSource = idempotentPost(demo.teacher(), "/api/v1/activities", demo.activity(List.of()), UUID.randomUUID(), Map.class);
        assertThat(oldSource.getStatusCode().value()).isEqualTo(409);
        assertThat(oldSource.getBody()).containsEntry("code", "DEMO_SOURCE_CHANGED");
        var foreignDraft = api().put(second.session(), path + "/attempts/me",
                Map.of("payload", payload("GF"), "segVersionId", newSeg), 0L, Map.class);
        assertThat(foreignDraft.getStatusCode().value()).isEqualTo(409);
        assertThat(foreignDraft.getBody()).containsEntry("code", "TEACHING_SEGMENTATION_MISMATCH");
        UUID activityId = UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
        assertThatThrownBy(() -> jdbc.update("update teaching_activity set segment_plan='[]' where id=?", activityId))
                .isInstanceOf(DataIntegrityViolationException.class);

        var key2 = publish(demo, path, "GF");
        save(second, path, demo.segmentation(), "GF");
        save(third, path, demo.segmentation(), "GF");
        try (var parallel = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2);
            var go = new CountDownLatch(1);
            var futures = List.of(second, third).stream().map(learner -> parallel.submit(() -> {
                ready.countDown();
                assertThat(go.await(10, TimeUnit.SECONDS)).isTrue();
                var reply = submit(learner, path, demo.segmentation(), UUID.randomUUID());
                assertThat(reply.getStatusCode().value()).isEqualTo(200);
                return feedback(learner, reply.getBody().get("snapshotId").toString()).getFirst();
            })).toList();
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            for (var future : futures) {
                assertThat(future.get(25, TimeUnit.SECONDS)).containsEntry("answerKeyId", key2)
                        .containsEntry("answerVersion", 2).containsEntry("expected", "GF").containsEntry("correct", true);
            }
        }
        assertThat(feedback(first, snapshot1)).isEqualTo(oldFeedback);
        assertThat(feedback(first, snapshot1).getFirst()).containsEntry("answerKeyId", key1)
                .containsEntry("answerVersion", 1).containsEntry("expected", "SF");
        var versions = api().get(demo.teacher(), path + "/answer-keys", Map.class);
        assertThat(versions.getStatusCode().value()).isEqualTo(200);
        assertThat((List<?>) versions.getBody().get("items")).hasSize(2);
        assertThat(versions.getBody()).containsEntry("total", 2);
        assertThat(api().get(first.session(), path + "/answer-keys", Map.class).getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void crossActivityAnswersAndCrossVersionFeedbackAreRejectedInPostgresql() {
        Source demo = publishedDemo();
        Learner learner = learner();
        String first = createActivity(demo, List.of(learner.id()));
        String second = createActivity(demo, List.of(learner.id()));
        publish(demo, first, "SF");
        UUID foreignKey = UUID.fromString(publish(demo, second, "GF"));
        save(learner, first, demo.segmentation(), "SF");
        UUID activityId = UUID.fromString(first.substring(first.lastIndexOf('/') + 1));
        UUID attemptId = jdbc.queryForObject("select id from training_attempt where activity_id=?", UUID.class, activityId);
        assertThatThrownBy(() -> jdbc.update("""
                insert into training_snapshot(id,attempt_id,answer_key_id,payload,content_hash)
                values (?,?,?,'{}',?)
                """, UUID.randomUUID(), attemptId, foreignKey, "d".repeat(64)))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("same activity");

        var submitted = submit(learner, first, demo.segmentation(), UUID.randomUUID());
        assertThat(submitted.getStatusCode().value()).isEqualTo(200);
        UUID snapshot = UUID.fromString(submitted.getBody().get("snapshotId").toString());
        UUID foreignItem = jdbc.queryForObject("select id from answer_item where answer_key_id=?", UUID.class, foreignKey);
        assertThatThrownBy(() -> jdbc.update("""
                insert into training_feedback(id,training_snapshot_id,answer_item_id,is_correct,difference,guide_ref)
                values (?,?,?,false,'wrong version','')
                """, UUID.randomUUID(), snapshot, foreignItem))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("snapshot answer version");
        assertThat(feedback(learner, snapshot.toString())).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("expected", "SF").containsEntry("correct", true));
    }

    @Test
    void teachingWritePreconditionsAndIdempotencyHeadersAreEnforced() {
        Source demo = publishedDemo();
        Learner learner = learner();
        String path = createActivity(demo, List.of(learner.id()));
        String own = path + "/attempts/me";
        String submit = path + "/attempts/submit";
        var before = api().get(learner.session(), own, Map.class);
        assertThat(before.getHeaders().getETag()).isEqualTo("\"0\"");
        var body = Map.of("payload", payload("SF"), "segVersionId", demo.segmentation());
        assertThat(api().put(learner.session(), own, body, null, Map.class).getStatusCode().value()).isEqualTo(428);
        save(learner, path, demo.segmentation(), "SF");
        var stale = api().put(learner.session(), own, body, 0L, Map.class);
        assertThat(stale.getStatusCode().value()).isEqualTo(412);
        assertThat(stale.getBody()).containsEntry("latestRevision", 1);
        assertThat(api().post(learner.session(), submit, Map.of(), Map.class).getStatusCode().value()).isEqualTo(428);
        UUID key = UUID.randomUUID();
        var response = submit(learner, path, demo.segmentation(), key);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(submit(learner, path, demo.segmentation(), key).getBody()).isEqualTo(response.getBody());
        var differentHeaders = api().headers(learner.session(), true);
        differentHeaders.set("If-Match", "\"2\"");
        differentHeaders.set("Idempotency-Key", key.toString());
        var collision = rest.exchange(submit, HttpMethod.POST, new HttpEntity<>(Map.of("segVersionId", demo.segmentation()), differentHeaders), Map.class);
        assertThat(collision.getStatusCode().value()).isEqualTo(409);
        assertThat(collision.getBody()).containsEntry("code", "IDEMPOTENCY_CONFLICT");
    }

    @Test
    void publishingWaitsForConcurrentDraftItemsAndValidatesThemBeforeCommitting() throws Exception {
        Source demo = publishedDemo();
        String path = createActivity(demo, List.of());
        var created = conditionalPost(demo.teacher(), path + "/answer-keys", Map.of("items", List.of(Map.of(
                "itemKey", "S1", "dimension", "ELEMENT_LABEL", "expectedValue", Map.of("labelCode", "SF")))),
                0, UUID.randomUUID());
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        UUID key = UUID.fromString(created.getBody().get("id").toString());
        try (var pool = Executors.newSingleThreadExecutor();
             var connection = java.util.Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
            connection.setAutoCommit(false);
            try (var insert = connection.prepareStatement("""
                    insert into answer_item(id,answer_key_id,item_key,dimension,expected_value,guide_section,enabled)
                    values (gen_random_uuid(),?,'legacy-boundary','BOUNDARY','{}','',true)
                    """)) {
                insert.setObject(1, key);
                insert.executeUpdate();
            }
            var publish = pool.submit(() -> conditionalPost(demo.teacher(), path + "/answer-keys/" + key + "/publish",
                    Map.of(), 1, UUID.randomUUID()));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
            boolean waiting = false;
            while (!waiting && System.nanoTime() < deadline) {
                waiting = Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists(select 1 from pg_stat_activity where wait_event_type = 'Lock'
                            and (query like 'select % from answer_key_version%for update%'
                                 or query like 'update answer_key_version set state%'))
                        """, Boolean.class));
                if (!waiting) {
                    Thread.sleep(20);
                }
            }
            assertThat(waiting).as("发布应等待答案项事务释放版本行锁").isTrue();
            connection.commit();
            var response = publish.get(20, TimeUnit.SECONDS);
            assertThat(response.getStatusCode().value()).isEqualTo(422);
            assertThat(response.getBody()).containsEntry("code", "UNANSWERABLE_ITEM");
            assertThat(jdbc.queryForObject("select state from answer_key_version where id=?", String.class, key))
                    .isEqualTo("DRAFT");
        }
    }


    private Source publishedDemo() {
        String teacher = uniqueLogin("source-teacher");
        UUID teacherId = fixtures.user(teacher, "TEACHER");
        UUID guide = fixtures.guide(teacherId);
        var source = fixtures.document(teacherId, "甲".repeat(60), true);
        var demo = publishTeachingDemo(teacherId, source.scopeId(), guide, source.text(), spans(20, 40, 60));
        return new Source(login(teacher), demo.reviewerLogin(), demo.annotatorLogin(), demo.task(),
                source.scopeId(), guide, demo.segmentation(), demo.snapshot());
    }

    private Learner learner() {
        String name = uniqueLogin("pinned-learner");
        return new Learner(fixtures.user(name, "STUDENT"), login(name));
    }

    @Test
    void newActivityRequiresPublishedDemoAndReplaysTheOriginalCreation() {
        var demo = publishedDemo();
        String path = "/api/v1/activities";
        var rawPlan = idempotentPost(demo.teacher(), path, Map.of("name", "未绑定示范",
                "scopeId", demo.scope(), "guideVersionId", demo.guide()), UUID.randomUUID(), Map.class);
        assertThat(rawPlan.getStatusCode().value()).isEqualTo(422);
        var body = Map.of("name", "绑定示范", "demoSnapshotId", demo.snapshot());
        UUID operation = UUID.randomUUID();
        var created = idempotentPost(demo.teacher(), path, body, operation, Map.class);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        assertThat(created.getBody()).containsEntry("demoFinalSnapshotId", demo.snapshot().toString());
        assertThat(idempotentPost(demo.teacher(), path, body, operation, Map.class).getBody())
                .isEqualTo(created.getBody());
        assertThat(idempotentPost(demo.teacher(), path, Map.of("name", "另一个活动",
                "demoSnapshotId", demo.snapshot()), operation, Map.class).getStatusCode().value()).isEqualTo(409);
    }

    @Test
    void trainingAnnotatorRequiresExplicitActivityAssignmentAndCurrentRole() {
        Source demo = publishedDemo();
        String name = uniqueLogin("training-annotator");
        UUID annotator = fixtures.user(name, "ANNOTATOR");
        String adminName = uniqueLogin("ineligible-admin");
        UUID admin = fixtures.user(adminName, "ADMIN");
        var learner = login(name);
        String path = createActivity(demo, List.of());
        assertThat(api().get(learner, path + "/attempts/me", Map.class).getStatusCode().value()).isEqualTo(403);

        var headers = api().headers(demo.teacher(), true);
        headers.setIfMatch("\"0\"");
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        var ineligible = rest.exchange(path + "/members", HttpMethod.PATCH,
                new HttpEntity<>(Map.of("add", List.of(admin)), headers), Map.class);
        assertThat(ineligible.getStatusCode().value()).isEqualTo(422);
        assertThat(ineligible.getBody()).containsEntry("code", "INELIGIBLE_LEARNER");
        var added = rest.exchange(path + "/members", HttpMethod.PATCH,
                new HttpEntity<>(Map.of("add", List.of(annotator)), headers), Map.class);
        assertThat(added.getStatusCode().value()).isEqualTo(200);
        assertThat((List<?>) added.getBody().get("members")).singleElement().satisfies(member ->
                assertThat(((Map<?, ?>) member).get("eligibility")).isEqualTo("TRAINED_ANNOTATOR"));
        save(new Learner(annotator, learner), path, demo.segmentation(), "SF");
        jdbc.update("update role_grant set revoked_at=now() where user_id=? and role_code='ANNOTATOR'", annotator);
        assertThat(api().get(learner, path + "/attempts/me", Map.class).getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void legacyBodyConditionsCannotReplaceTeachingHeaders() {
        Source demo = publishedDemo();
        Learner learner = learner();
        String path = createActivity(demo, List.of(learner.id()));
        var save = Map.of("expectedRevision", 0, "payload", payload("SF"));
        assertThat(api().put(learner.session(), path + "/attempts/me", save, null, Map.class).getStatusCode().value())
                .isEqualTo(428);
        assertThat(api().put(learner.session(), path + "/attempts/me", save, 0L, Map.class).getStatusCode().value())
                .isEqualTo(400);
        var firstSaveHeaders = api().headers(learner.session(), true);
        firstSaveHeaders.setIfMatch("\"0\"");
        assertThat(rest.exchange(path + "/attempts/me", HttpMethod.PUT,
                new HttpEntity<>(Map.of("segVersionId", demo.segmentation(), "payload", payload("SF")), firstSaveHeaders),
                Map.class).getStatusCode().value()).isEqualTo(428);
        save(learner, path, demo.segmentation(), "SF");
        var submit = Map.of("revision", 1, "operationId", UUID.randomUUID());
        assertThat(api().post(learner.session(), path + "/attempts/submit", submit, Map.class).getStatusCode().value())
                .isEqualTo(428);
        assertThat(api().postWrite(learner.session(), path + "/attempts/submit", submit, 1L, Map.class)
                .getStatusCode().value()).isEqualTo(400);
    }

    private String createActivity(Source demo, List<UUID> learners) {
        var response = idempotentPost(demo.teacher(), "/api/v1/activities", demo.activity(learners), UUID.randomUUID(), Map.class);
        assertThat(response.getStatusCode().value()).as("%s", response.getBody()).isEqualTo(201);
        assertThat(response.getBody()).containsEntry("standardSegVersionId", demo.segmentation().toString())
                .containsEntry("demoFinalSnapshotId", demo.snapshot().toString());
        return "/api/v1/activities/" + response.getBody().get("id");
    }

    private String publish(Source demo, String path, String label) {
        var activity = api().get(demo.teacher(), path, Map.class).getBody();
        long revision = ((Number) activity.get("revision")).longValue();
        var answer = conditionalPost(demo.teacher(), path + "/answer-keys", Map.of("publish", true, "items",
                List.of(Map.of("itemKey", "S1", "dimension", "ELEMENT_LABEL", "expectedValue", Map.of("labelCode", label)))),
                revision, UUID.randomUUID());
        assertThat(answer.getStatusCode().value()).isEqualTo(201);
        assertThat(answer.getBody()).containsEntry("state", "PUBLISHED");
        return answer.getBody().get("id").toString();
    }

    @Test
    void boundActivityRequiresVersionsForMemberAndAtomicAnswerChanges() {
        Source demo = publishedDemo();
        Learner learner = learner();
        String path = createActivity(demo, List.of());
        var people = Map.of("add", List.of(learner.id()));
        assertThat(api().patch(demo.teacher(), path + "/members", people, Map.class).getStatusCode().value()).isEqualTo(428);
        var headers = api().headers(demo.teacher(), true);
        headers.set("If-Match", "\"0\"");
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        var members = rest.exchange(path + "/members", HttpMethod.PATCH, new HttpEntity<>(people, headers), Map.class);
        assertThat(members.getStatusCode().value()).isEqualTo(200);
        assertThat(members.getHeaders().getETag()).isEqualTo("\"1\"");
        assertThat(rest.exchange(path + "/members", HttpMethod.PATCH, new HttpEntity<>(people, headers), Map.class).getBody())
                .isEqualTo(members.getBody());
        var activityPage = api().get(learner.session(), "/api/v1/activities?page=1&pageSize=1", Map.class);
        assertThat(activityPage.getBody()).containsEntry("total", 1).containsEntry("page", 1).containsEntry("pageSize", 1);
        assertThat((List<?>) activityPage.getBody().get("items")).hasSize(1);
        var answer = Map.of("publish", true, "items", List.of(Map.of(
                "itemKey", "S1", "dimension", "ELEMENT_LABEL", "expectedValue", Map.of("labelCode", "SF"))));
        assertThat(api().post(demo.teacher(), path + "/answer-keys", answer, Map.class).getStatusCode().value())
                .isEqualTo(428);
        assertThat(conditionalPost(demo.teacher(), path + "/answer-keys", answer, 0, UUID.randomUUID())
                .getStatusCode().value()).isEqualTo(412);
        UUID key = UUID.randomUUID();
        var published = conditionalPost(demo.teacher(), path + "/answer-keys", answer, 1, key);
        assertThat(published.getStatusCode().value()).isEqualTo(201);
        assertThat(published.getBody()).containsEntry("state", "PUBLISHED").containsEntry("versionNo", 1)
                .containsEntry("segVersionId", demo.segmentation().toString());
        assertThat(published.getHeaders().getETag()).isEqualTo("\"2\"");
        var replay = conditionalPost(demo.teacher(), path + "/answer-keys", answer, 1, key);
        assertThat(replay.getBody()).isEqualTo(published.getBody());
        assertThat(replay.getHeaders().getETag()).isEqualTo(published.getHeaders().getETag());
        var filtered = api().get(demo.teacher(), path + "/answer-keys?versionNo=1&state=PUBLISHED&page=1&pageSize=1", Map.class);
        assertThat(filtered.getBody()).containsEntry("total", 1).containsEntry("pageSize", 1);
        assertThat((List<?>) filtered.getBody().get("items")).hasSize(1);
    }

    private Map<String, Object> payload(String label) {
        return Map.of("schemaVersion", "1.0", "elements", List.of(Map.of("segmentKey", "S1", "labelCode", label)),
                "relationNodes", List.of(), "roots", List.of());
    }

    private void save(Learner learner, String path, UUID segmentation, String label) {
        var response = api().put(learner.session(), path + "/attempts/me",
                Map.of("payload", payload(label), "segVersionId", segmentation), 0L, Map.class);
        assertThat(response.getStatusCode().value()).as("%s", response.getBody()).isEqualTo(200);
    }

    private ResponseEntity<Map> submit(Learner learner, String path, UUID segmentation, UUID key) {
        var headers = api().headers(learner.session(), true);
        headers.set("If-Match", "\"1\"");
        headers.set("Idempotency-Key", key.toString());
        return rest.exchange(path + "/attempts/submit", HttpMethod.POST,
                new HttpEntity<>(Map.of("segVersionId", segmentation), headers), Map.class);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> feedback(Learner learner, String snapshot) {
        var feedback = api().get(learner.session(), "/api/v1/training-snapshots/" + snapshot + "/feedback", List.class);
        assertThat(feedback.getStatusCode().value()).isEqualTo(200);
        return feedback.getBody();
    }
}
