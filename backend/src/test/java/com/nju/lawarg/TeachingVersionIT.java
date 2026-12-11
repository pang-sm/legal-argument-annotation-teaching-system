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
        var versions = api().get(demo.teacher(), path + "/answer-keys", List.class);
        assertThat(versions.getStatusCode().value()).isEqualTo(200);
        assertThat(versions.getBody()).hasSize(2);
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
        var created = api().post(demo.teacher(), path + "/answer-keys", Map.of("items", List.of(Map.of(
                "itemKey", "S1", "dimension", "ELEMENT_LABEL", "expectedValue", Map.of("labelCode", "SF")))), Map.class);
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
            var publish = pool.submit(() ->
                    api().post(demo.teacher(), path + "/answer-keys/" + key + "/publish", Map.of(), Map.class));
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
        String reviewer = uniqueLogin("source-reviewer");
        String annotator = uniqueLogin("source-annotator");
        UUID teacherId = fixtures.user(teacher, "TEACHER");
        UUID reviewerId = fixtures.user(reviewer, "ADJUDICATOR");
        UUID annotatorId = fixtures.user(annotator, "ANNOTATOR");
        UUID guide = fixtures.guide(teacherId);
        var source = fixtures.document(teacherId, "甲".repeat(60), true);
        UUID task = UUID.randomUUID(), segVersion = UUID.randomUUID(), snapshot = UUID.randomUUID();
        jdbc.update("""
                insert into annotation_task(id,name,scope_id,guide_version_id,kind,created_by,demo_state)
                values (?,'发布示范夹具',?,?,'DEMO',?,'PUBLISHED')
                """, task, source.scopeId(), guide, teacherId);
        jdbc.update("""
                insert into task_member(id,task_id,user_id,member_kind)
                values (gen_random_uuid(),?,?,'ADJUDICATOR'),(gen_random_uuid(),?,?,'ANNOTATOR')
                """, task, reviewerId, task, annotatorId);
        jdbc.update("""
                insert into segmentation_version(id,task_id,kind,state,scope_id,confirmed_by,content_hash)
                values (?,?,'UNIFIED','CONFIRMED',?,?,?)
                """, segVersion, task, source.scopeId(), reviewerId, "a".repeat(64));
        jdbc.update("""
                insert into segment(id,seg_version_id,ordinal,start_cp,end_cp,quote_text)
                select gen_random_uuid(),?,ord,(ord - 1)*20,ord*20,repeat('甲',20) from generate_series(1,3) ord
                """, segVersion);
        jdbc.update("""
                insert into annotation_snapshot(id,task_id,source_kind,seg_version_id,guide_version_id,content_hash)
                values (?,?,'FINAL',?,?,?)
                """, snapshot, task, segVersion, guide, "b".repeat(64));
        jdbc.update("update annotation_task set active_seg_id=?, current_final_id=? where id=?", segVersion, snapshot, task);
        return new Source(login(teacher), reviewer, annotator, task, source.scopeId(), guide, segVersion, snapshot);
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

    private String createActivity(Source demo, List<UUID> learners) {
        var response = idempotentPost(demo.teacher(), "/api/v1/activities", demo.activity(learners), UUID.randomUUID(), Map.class);
        assertThat(response.getStatusCode().value()).as("%s", response.getBody()).isEqualTo(201);
        assertThat(response.getBody()).containsEntry("standardSegVersionId", demo.segmentation().toString())
                .containsEntry("demoFinalSnapshotId", demo.snapshot().toString());
        return "/api/v1/activities/" + response.getBody().get("id");
    }

    private String publish(Source demo, String path, String label) {
        var answer = api().post(demo.teacher(), path + "/answer-keys", Map.of("items", List.of(Map.of(
                "itemKey", "S1", "dimension", "ELEMENT_LABEL", "expectedValue", Map.of("labelCode", label)))), Map.class);
        assertThat(answer.getStatusCode().value()).isEqualTo(201);
        var key = answer.getBody().get("id").toString();
        assertThat(api().post(demo.teacher(), path + "/answer-keys/" + key + "/publish", Map.of(), Map.class)
                .getStatusCode().value()).isEqualTo(200);
        return key;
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
