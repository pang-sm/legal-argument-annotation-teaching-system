package com.nju.lawarg;

import com.nju.lawarg.support.TestApi;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** B-2/B-3/B-4: real HTTP, PostgreSQL locks, immutable snapshots and transactional receipts. */
class TransactionCorrectnessIT extends SupportFlows {
    private Map<String, Object> unifiedBody(Flow f, UUID operation) {
        var adj = login(f.world().adjudicatorLogin());
        var metric = recordMetric(adj, f.taskId(), f.definitionId(), List.of(f.proposalA(), f.proposalB()));
        return new LinkedHashMap<>(Map.of("proposalIds", List.of(f.proposalA(), f.proposalB()),
                "spans", spans(10, 30, 60), "metricId", metric.getBody().get("id"),
                "reason", "B-2 regression", "operationId", operation));
    }

    private long taskRevision(Flow f) {
        return jdbc.queryForObject("select revision from annotation_task where id=?", Long.class, f.taskId());
    }

    private ResponseEntity<Map> unify(Flow f, TestApi.Session session, Map<String, Object> body) {
        return unify(f, session, body, taskRevision(f));
    }

    private ResponseEntity<Map> unify(Flow f, TestApi.Session session, Map<String, Object> body, long revision) {
        return versionedPost(session, "/api/v1/tasks/" + f.taskId() + "/unified-segmentations", body, revision);
    }

    @Test
    void unifiedReplayReturnsOriginalReceiptWithoutRepeatedInvalidation() {
        Flow f = prepareFlow("unified-replay", "SF", "SF");
        var session = login(f.world().adjudicatorLogin());
        UUID operation = UUID.randomUUID();
        var body = unifiedBody(f, operation);
        long revision = taskRevision(f);
        var first = unify(f, session, body, revision);
        assertThat(first.getStatusCode().value()).isEqualTo(200);
        int events = count("version_validity", "changed_by", f.world().adjudicatorId());
        var replay = unify(f, session, body, revision);
        assertThat(replay.getBody()).isEqualTo(first.getBody());
        assertThat(count("version_validity", "changed_by", f.world().adjudicatorId())).isEqualTo(events);
        assertThat(count("segmentation_version", "task_id", f.taskId())).isEqualTo(4);
        assertThat(jdbc.queryForObject("select count(*) from operation_receipt where operation_id=?",
                Integer.class, operation)).isEqualTo(1);
        jdbc.update("update role_grant set revoked_at=now() where user_id=? and role_code='ADJUDICATOR'", f.world().adjudicatorId());
        assertThat(unify(f, session, body, revision).getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void unifiedKeyRejectsDifferentContentWithoutMutatingState() {
        Flow f = prepareFlow("unified-key", "SF", "SF");
        var session = login(f.world().adjudicatorLogin());
        var body = unifiedBody(f, UUID.randomUUID());
        long revision = taskRevision(f);
        var first = unify(f, session, body, revision);
        assertThat(first.getStatusCode().value()).isEqualTo(200);
        body.put("reason", "different rationale");
        var conflict = unify(f, session, body, revision);
        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(conflict.getBody().get("code")).isEqualTo("IDEMPOTENCY_CONFLICT");
        assertThat(count("segmentation_version", "task_id", f.taskId())).isEqualTo(4);
    }

    @Test
    void concurrentUnifiedRequestsWithSameKeyCreateOneVersion() throws Exception {
        Flow f = prepareFlow("unified-concurrent", "SF", "SF");
        var session = login(f.world().adjudicatorLogin());
        var body = unifiedBody(f, UUID.randomUUID());
        long revision = taskRevision(f);
        var replies = concurrently(() -> unify(f, session, body, revision));
        assertThat(replies).allSatisfy(r -> assertThat(r.getStatusCode().value()).isEqualTo(200));
        assertThat(replies.get(0).getBody()).isEqualTo(replies.get(1).getBody());
        assertThat(count("segmentation_version", "task_id", f.taskId())).isEqualTo(4);
    }

    @Test
    void failedUnifiedRequestDoesNotConsumeKey() {
        Flow f = prepareFlow("unified-failed", "SF", "SF");
        var session = login(f.world().adjudicatorLogin());
        var body = unifiedBody(f, UUID.randomUUID());
        var validSpans = body.put("spans", spans(59));
        assertThat(unify(f, session, body).getStatusCode().value()).isEqualTo(422);
        assertThat(count("segmentation_version", "task_id", f.taskId())).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from operation_receipt where operation_id=?",
                Integer.class, body.get("operationId"))).isZero();
        body.put("spans", validSpans);
        assertThat(unify(f, session, body).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void receiptWriteFailureRollsBackUnifiedPointerInvalidationAndAuditTogether() {
        Flow f = prepareFlow("unified-rollback", "SF", "SF");
        var session = login(f.world().adjudicatorLogin());
        UUID operation = UUID.randomUUID();
        var body = unifiedBody(f, operation);
        int events = count("version_validity", "changed_by", f.world().adjudicatorId());
        String constraint = "reject_receipt_" + operation.toString().replace("-", "");
        jdbc.execute("alter table operation_receipt add constraint " + constraint + " check (operation_id <> '" + operation + "'::uuid)");
        try {
            assertThat(unify(f, session, body).getStatusCode().is2xxSuccessful()).isFalse();
            assertThat(count("segmentation_version", "task_id", f.taskId())).isEqualTo(3);
            assertThat(count("version_validity", "changed_by", f.world().adjudicatorId())).isEqualTo(events);
            assertThat(jdbc.queryForObject("select active_seg_id from annotation_task where id=?", UUID.class, f.taskId())).isEqualTo(f.segVersionId());
            assertThat(jdbc.queryForObject("select count(*) from audit_event where operation_id=?", Integer.class, operation)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from operation_receipt where operation_id=?", Integer.class, operation)).isZero();
        } finally {
            jdbc.execute("alter table operation_receipt drop constraint " + constraint);
        }
        assertThat(unify(f, session, body).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void staleGraphConfirmationAndDirectDecisionCannotConfirmUnreviewedRevision() {
        Flow f = prepareFlow("old-graph", "SF", "SF");
        var session = login(f.world().adjudicatorLogin());
        long reviewed = revision(adjudicationDraft(session, f.taskId()));
        adoptElement(session, f.taskId(), f.snapshotA(), f.segmentIds().get(0), "other window");
        long latest = revision(adjudicationDraft(session, f.taskId()));
        var response = api().post(session, "/api/v1/tasks/" + f.taskId() + "/graph-confirmation",
                Map.of("reason", "old graph", "expectedRevision", reviewed, "expectedSegVersionId", f.segVersionId()), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody().get("latestRevision")).isEqualTo((int) latest);
        var missing = api().postWrite(session, "/api/v1/tasks/" + f.taskId() + "/decisions",
                Map.of("action", "CONFIRM_GRAPH", "reason", "missing revision", "segVersionId", f.segVersionId()),
                null, Map.class);
        assertThat(missing.getStatusCode().value()).isEqualTo(428);
        var after = adjudicationDraft(session, f.taskId());
        assertThat(after.get("graphConfirmed")).isEqualTo(false);
        assertThat(revision(after)).isEqualTo(latest);
        var fresh = api().post(session, "/api/v1/tasks/" + f.taskId() + "/graph-confirmation",
                Map.of("reason", "reviewed latest", "expectedRevision", latest, "expectedSegVersionId", f.segVersionId()), Map.class);
        assertThat(fresh.getStatusCode().value()).isEqualTo(200);
        assertThat(fresh.getBody().get("graphConfirmed")).isEqualTo(true);
    }

    @Test
    void concurrentGraphConfirmationAndEditPermitOnlyOneRevisionWriter() throws Exception {
        Flow f = prepareFlow("graph-race", "SF", "SF");
        var session = login(f.world().adjudicatorLogin());
        long reviewed = revision(adjudicationDraft(session, f.taskId()));
        // Ensure a stored draft exists so this checks CAS against a persisted revision too.
        adoptElement(session, f.taskId(), f.snapshotA(), f.segmentIds().get(0), "initial");
        reviewed = revision(adjudicationDraft(session, f.taskId()));
        final long expected = reviewed;
        var replies = concurrently(
                () -> api().post(session, "/api/v1/tasks/" + f.taskId() + "/graph-confirmation",
                        Map.of("reason", "review", "expectedRevision", expected, "expectedSegVersionId", f.segVersionId()), Map.class),
                () -> decide(session, f.taskId(), Map.of("action", "RELABEL", "targetKind", "ELEMENT",
                        "targetKey", f.segmentIds().get(0), "newValue", Map.of("labelCode", "GF"),
                        "reason", "edit", "expectedRevision", expected)));
        int graphStatus = replies.get(0).getStatusCode().value();
        int decisionStatus = replies.get(1).getStatusCode().value();
        if (graphStatus == 200) {
            assertThat(decisionStatus).isEqualTo(412);
        } else {
            assertThat(graphStatus).isEqualTo(409);
            assertThat(decisionStatus).isEqualTo(200);
        }
        assertThat(revision(adjudicationDraft(session, f.taskId()))).isEqualTo(expected + 1);
    }

    @Test
    void graphReadWaitsForTaskWriterSoGraphAndRevisionCannotMix() throws Exception {
        Flow f = prepareFlow("graph-read-lock", "SF", "SF");
        var session = login(f.world().adjudicatorLogin());
        adoptElement(session, f.taskId(), f.snapshotA(), f.segmentIds().get(0), "persist initial revision");
        long before = revision(adjudicationDraft(session, f.taskId()));
        try (var connection = jdbc.getDataSource().getConnection(); var executor = Executors.newSingleThreadExecutor()) {
            connection.setAutoCommit(false);
            try (var lock = connection.prepareStatement("select id from annotation_task where id=? for update")) {
                lock.setObject(1, f.taskId());
                lock.executeQuery().close();
            }
            var started = new CountDownLatch(1);
            var read = executor.submit(() -> {
                started.countDown();
                return adjudicationDraft(session, f.taskId());
            });
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            try {
                assertThatThrownBy(() -> read.get(1, TimeUnit.SECONDS)).isInstanceOf(java.util.concurrent.TimeoutException.class);
                try (var update = connection.prepareStatement("update adjudication_draft set revision=revision+1 where task_id=?")) {
                    update.setObject(1, f.taskId());
                    update.executeUpdate();
                }
            } finally {
                connection.commit();
            }
            assertThat(revision(read.get(20, TimeUnit.SECONDS))).isEqualTo(before + 1);
        }
    }

    @Test
    void graphConfirmationCannotCrossSegmentationEvenWhenDraftRevisionMatches() {
        Flow f = prepareFlow("graph-seg-change", "SF", "SF");
        var session = login(f.world().adjudicatorLogin());
        long reviewed = revision(adjudicationDraft(session, f.taskId()));
        assertThat(unify(f, session, unifiedBody(f, UUID.randomUUID())).getStatusCode().value()).isEqualTo(200);
        var response = api().post(session, "/api/v1/tasks/" + f.taskId() + "/graph-confirmation",
                Map.of("reason", "old segmentation graph", "expectedRevision", reviewed,
                        "expectedSegVersionId", f.segVersionId()), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(adjudicationDraft(session, f.taskId()).get("graphConfirmed")).isEqualTo(false);
    }

    private record Attempt(UUID activity, TestApi.Session student, Map<String, Object> submit) { }

    private Attempt attempt() {
        String teacher = uniqueLogin("receipt-teacher"), student = uniqueLogin("receipt-student");
        UUID teacherId = fixtures.user(teacher, "TEACHER"), studentId = fixtures.user(student, "STUDENT");
        var guide = fixtures.guide(teacherId);
        var source = fixtures.document(teacherId, "教学文本", true);
        UUID activity = legacyActivity("receipt regression", teacherId, source.scopeId(), guide, source.text(),
                List.of(Map.of("key", "S1", "startCp", 0, "endCp", 4)), List.of(studentId));
        var session = login(student);
        var saved = api().put(session, "/api/v1/activities/" + activity + "/attempts/me", Map.of(
                "expectedRevision", 0, "payload", Map.of("schemaVersion", "1.0", "elements",
                        List.of(Map.of("segmentKey", "S1", "labelCode", "SF")), "relationNodes", List.of(), "roots", List.of())), 0L, Map.class);
        assertThat(saved.getStatusCode().value()).isEqualTo(200);
        return new Attempt(activity, session, new LinkedHashMap<>(Map.of("revision", saved.getBody().get("revision"),
                "operationId", UUID.randomUUID())));
    }

    private ResponseEntity<Map> submit(Attempt a) {
        return api().post(a.student(), "/api/v1/activities/" + a.activity() + "/attempts/submit", a.submit(), Map.class);
    }

    @Test
    void teachingReplayReturnsSnapshotEvenThoughSubmissionAdvancedRevision() {
        Attempt a = attempt();
        var first = submit(a);
        assertThat(first.getStatusCode().value()).isEqualTo(200);
        var replay = submit(a);
        assertThat(replay.getStatusCode().value()).isEqualTo(200);
        assertThat(replay.getBody()).isEqualTo(first.getBody());
        assertThat(count("training_snapshot", "attempt_id", UUID.fromString(jdbc.queryForObject(
                "select id::text from training_attempt where activity_id=?", String.class, a.activity())))).isEqualTo(1);
        a.submit().put("revision", 999);
        var different = submit(a);
        assertThat(different.getStatusCode().value()).isEqualTo(409);
        assertThat(different.getBody().get("code")).isEqualTo("IDEMPOTENCY_CONFLICT");
    }

    @Test
    void concurrentTeachingSubmissionReplaysOneSnapshot() throws Exception {
        Attempt a = attempt();
        var replies = concurrently(() -> submit(a));
        assertThat(replies).allSatisfy(r -> assertThat(r.getStatusCode().value()).isEqualTo(200));
        assertThat(replies.get(0).getBody()).isEqualTo(replies.get(1).getBody());
        assertThat(jdbc.queryForObject("select count(*) from training_snapshot s join training_attempt a on a.id=s.attempt_id where a.activity_id=?",
                Integer.class, a.activity())).isEqualTo(1);
    }

    @Test
    void twoAnnotationWindowsSavingTheSameRevisionProduceOneWriteAndOneConflict() throws Exception {
        Flow f = prepareFlow("draft-two-windows", "SF", "SF");
        var session = login(f.world().annotatorALogin());
        long expected = revision(getDraft(f.world().annotatorALogin(), f.taskId()));
        var body = Map.of("segVersionId", f.segVersionId(), "guideVersionId", f.world().guideId(),
                "elements", elements(f.segmentIds().get(0), "SF", f.segmentIds().get(1), "SM", f.segmentIds().get(2), "GM-L"),
                "relationNodes", List.of(), "roots", List.of());
        var replies = concurrently(() -> api().put(session, "/api/v1/tasks/" + f.taskId() + "/drafts/me", body, expected, Map.class));
        assertThat(replies.stream().map(r -> r.getStatusCode().value()).toList()).containsExactlyInAnyOrder(200, 412);
        assertThat(revision(getDraft(f.world().annotatorALogin(), f.taskId()))).isEqualTo(expected + 1);
    }

    @Test
    void teachingReceiptFailureRollsBackSnapshotAndSubmittedState() {
        Attempt a = attempt();
        UUID operation = (UUID) a.submit().get("operationId");
        String constraint = "reject_teaching_" + operation.toString().replace("-", "");
        jdbc.execute("alter table operation_receipt add constraint " + constraint + " check (operation_id <> '" + operation + "'::uuid)");
        try {
            assertThat(submit(a).getStatusCode().is2xxSuccessful()).isFalse();
            var current = api().get(a.student(), "/api/v1/activities/" + a.activity() + "/attempts/me", Map.class).getBody();
            assertThat(current.get("submitted")).isEqualTo(false);
            assertThat(current.get("revision").toString()).isEqualTo(a.submit().get("revision").toString());
            assertThat(jdbc.queryForObject("select count(*) from training_snapshot s join training_attempt a on a.id=s.attempt_id where a.activity_id=?",
                    Integer.class, a.activity())).isZero();
        } finally {
            jdbc.execute("alter table operation_receipt drop constraint " + constraint);
        }
        assertThat(submit(a).getStatusCode().value()).isEqualTo(200);
    }

    private int count(String table, String column, UUID id) {
        return jdbc.queryForObject("select count(*) from " + table + " where " + column + "=?", Integer.class, id);
    }

    @SafeVarargs
    private final List<ResponseEntity<Map>> concurrently(Supplier<ResponseEntity<Map>>... calls) throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var futures = new ArrayList<java.util.concurrent.Future<ResponseEntity<Map>>>();
            for (int i = 0; i < 2; i++) {
                var call = calls[i % calls.length];
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                    return call.get();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return List.of(futures.get(0).get(30, TimeUnit.SECONDS), futures.get(1).get(30, TimeUnit.SECONDS));
        }
    }
}
