package com.nju.lawarg;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

class AnnotationIT extends SupportFlows {

    @Test
    void draftBeforeUnifiedSegmentationIsRejected() {
        World world = world("no-unified");
        Map<String, Object> task = createFormalTask(world, "未统一切割");
        UUID taskId = UUID.fromString(task.get("id").toString());
        ResponseEntity<Map> response = api().get(login(world.annotatorALogin()),
                "/api/v1/tasks/" + taskId + "/drafts/me", Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody().get("code")).isEqualTo("NO_UNIFIED_SEGMENTATION");
    }

    @Test
    void invalidNestedRelationIsRejectedAndNothingIsSaved() {
        Flow flow = prepareFlow("badrel", "SF", "SF");
        List<Map<String, Object>> segments = (List<Map<String, Object>>) getDraft(
                flow.world().annotatorALogin(), flow.taskId()).get("segments");
        // 已有草稿；用环状关系覆盖同一草稿，必须整条被拒绝
        long revision = ((Number) getDraft(flow.world().annotatorALogin(), flow.taskId()).get("revision"))
                .longValue();
        List<Map<String, Object>> elements = new ArrayList<>();
        for (var segment : segments) {
            elements.add(Map.of("segmentId", segment.get("segmentId"), "labelCode", "SF"));
        }
        String r1 = UUID.randomUUID().toString();
        String r2 = UUID.randomUUID().toString();
        List<Map<String, Object>> cyclic = List.of(
                relation(r1, "S", List.of(argSegment(flow.segmentIds().get(0)), argRelation(r2))),
                relation(r2, "A", List.of(argSegment(flow.segmentIds().get(1)), argRelation(r1))));
        ResponseEntity<Map> rejected = saveDraft(flow.world().annotatorALogin(), flow.taskId(),
                elements, cyclic, List.of(r1), revision);
        assertThat(rejected.getStatusCode().value()).isEqualTo(422);
        assertThat(rejected.getBody().get("code")).isEqualTo("RELATION_INVALID");

        // 失败不改动旧草稿
        Map<String, Object> after = getDraft(flow.world().annotatorALogin(), flow.taskId());
        assertThat(((Number) after.get("revision")).longValue()).isEqualTo(revision);
        assertThat(after.get("roots")).isEqualTo(List.of(flow.relationNodeA()));
    }

    @Test
    void malformedElementsCannotSilentlyReplaceExistingAnnotations() {
        var flow = prepareFlow("bad-element", "SF", "SF");
        var owner = flow.world().annotatorALogin();
        var before = getDraft(owner, flow.taskId());
        var elements = new ArrayList<Map<String, Object>>();
        elements.add(null);
        elements.add(Map.of("labelCode", "SF"));
        for (var element : elements) {
            var response = saveDraft(owner, flow.taskId(), java.util.Collections.singletonList(element),
                    List.of(), List.of(), revision(before));
            assertThat(response.getStatusCode().value()).isEqualTo(422);
            assertThat(response.getBody()).containsEntry("code", "UNKNOWN_SEGMENT");
            var after = getDraft(owner, flow.taskId());
            assertThat(after).containsEntry("revision", before.get("revision"))
                    .containsEntry("elements", before.get("elements")).containsEntry("roots", before.get("roots"));
        }
    }

    @Test
    void submissionRequiresEverySegmentLabelled() {
        World world = worldWithText("incomplete", "甲".repeat(60));
        Map<String, Object> task = createFormalTask(world, "未标完");
        UUID taskId = UUID.fromString(task.get("id").toString());
        List<Map<String, Object>> spans = spans(20, 40, 60);
        saveProposal(world.annotatorALogin(), taskId, spans, 0);
        saveProposal(world.annotatorBLogin(), taskId, spans, 0);
        submitProposal(world.annotatorALogin(), taskId,
                ((Number) getProposal(world.annotatorALogin(), taskId).get("revision")).longValue());
        submitProposal(world.annotatorBLogin(), taskId,
                ((Number) getProposal(world.annotatorBLogin(), taskId).get("revision")).longValue());
        UUID definitionId = newMetricDefinition();
        confirmMetricDefinition(fixtures.user(uniqueLogin("incomplete-admin"), "ADMIN"), definitionId);
        var adjudicator = login(world.adjudicatorLogin());
        String pa = String.valueOf(getProposal(world.annotatorALogin(), taskId).get("segVersionId"));
        String pb = String.valueOf(getProposal(world.annotatorBLogin(), taskId).get("segVersionId"));
        var metric = recordMetric(adjudicator, taskId, definitionId, List.of(pa, pb));
        confirmUnified(adjudicator, taskId, List.of(pa, pb), spans,
                UUID.fromString(String.valueOf(metric.getBody().get("id"))));

        Map<String, Object> draft = getDraft(world.annotatorALogin(), taskId);
        List<Map<String, Object>> segments = (List<Map<String, Object>>) draft.get("segments");
        String s1 = String.valueOf(segments.get(0).get("segmentId"));
        saveDraft(world.annotatorALogin(), taskId,
                List.of(Map.of("segmentId", s1, "labelCode", "SF")), List.of(), List.of(), 0);
        long revision = ((Number) getDraft(world.annotatorALogin(), taskId).get("revision")).longValue();
        ResponseEntity<Map> submitted = submitAnnotation(world.annotatorALogin(), taskId, revision,
                UUID.fromString(String.valueOf(draft.get("segVersionId"))));
        assertThat(submitted.getStatusCode().value()).isEqualTo(422);
        assertThat(submitted.getBody().get("code")).isEqualTo("INCOMPLETE_ANNOTATION");
    }

    @Test
    void submissionIsIdempotentAndConflictingReuseIsRejected() {
        Flow flow = prepareFlow("idem", "SF", "SF");
        long revision = ((Number) getDraft(flow.world().annotatorALogin(), flow.taskId()).get("revision"))
                .longValue();
        UUID operationId = UUID.randomUUID();
        ResponseEntity<Map> first = submitAnnotation(flow.world().annotatorALogin(), flow.taskId(),
                revision, flow.segVersionId(), operationId);
        assertThat(first.getStatusCode().value()).isEqualTo(200);
        ResponseEntity<Map> again = submitAnnotation(flow.world().annotatorALogin(), flow.taskId(),
                revision, flow.segVersionId(), operationId);
        assertThat(again.getStatusCode().value()).isEqualTo(200);
        assertThat(again.getBody().get("snapshotId")).isEqualTo(first.getBody().get("snapshotId"));

        ResponseEntity<Map> conflict = submitAnnotation(flow.world().annotatorALogin(), flow.taskId(),
                revision + 99, flow.segVersionId(), operationId);
        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(conflict.getBody().get("code")).isEqualTo("IDEMPOTENCY_CONFLICT");
    }

    @Test
    void concurrentSavesOnSameRevisionAllowExactlyOneWinner() throws Exception {
        Flow flow = prepareFlow("concurrent", "SF", "SF");
        var session = login(flow.world().annotatorALogin());
        List<Map<String, Object>> elements = new ArrayList<>();
        for (String segmentId : flow.segmentIds()) {
            elements.add(Map.of("segmentId", segmentId, "labelCode", "SF"));
        }
        long baseRevision = ((Number) getDraft(flow.world().annotatorALogin(), flow.taskId()).get("revision"))
                .longValue();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        Callable<Integer> task = () -> api().put(session,
                "/api/v1/tasks/" + flow.taskId() + "/drafts/me",
                Map.of("elements", elements, "relationNodes", List.of(), "roots", List.of()),
                baseRevision, Map.class).getStatusCode().value();
        Future<Integer> one = pool.submit(task);
        Future<Integer> two = pool.submit(task);
        int statusOne = one.get();
        int statusTwo = two.get();
        pool.shutdown();

        assertThat(List.of(statusOne, statusTwo)).containsExactlyInAnyOrder(200, 412);
    }

    @Test
    void conditionalSubmissionUsesHeaderRevisionAndIdempotencyWithoutLeakingOtherDrafts() {
        Flow flow = prepareFlow("conditional-submit", "SF", "SF");
        String base = "/api/v1/tasks/" + flow.taskId();
        var author = login(flow.world().annotatorALogin());
        var draft = getDraft(flow.world().annotatorALogin(), flow.taskId());
        long revision = revision(draft);
        var body = Map.of("segVersionId", flow.segVersionId());
        var headers = api().headers(author, true);
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        var missing = rest.exchange(base + "/submissions", org.springframework.http.HttpMethod.POST,
                new org.springframework.http.HttpEntity<>(body, headers), Map.class);
        assertThat(missing.getStatusCode().value()).isEqualTo(428);
        headers.setIfMatch("\"" + (revision + 1) + "\"");
        var stale = rest.exchange(base + "/submissions", org.springframework.http.HttpMethod.POST,
                new org.springframework.http.HttpEntity<>(body, headers), Map.class);
        assertThat(stale.getStatusCode().value()).isEqualTo(412);
        assertThat(stale.getBody()).containsEntry("latestRevision", (int) revision);
        headers.setIfMatch("\"" + revision + "\"");
        var request = new org.springframework.http.HttpEntity<>(body, headers);
        var first = rest.exchange(base + "/submissions", org.springframework.http.HttpMethod.POST, request, Map.class);
        var replay = rest.exchange(base + "/submissions", org.springframework.http.HttpMethod.POST, request, Map.class);
        assertThat(first.getStatusCode().value()).isEqualTo(200);
        assertThat(replay.getBody()).isEqualTo(first.getBody());
        headers.setIfMatch("\"" + (revision + 1) + "\"");
        assertThat(rest.exchange(base + "/submissions", org.springframework.http.HttpMethod.POST,
                new org.springframework.http.HttpEntity<>(body, headers), Map.class).getStatusCode().value()).isEqualTo(409);
        assertThat(api().get(login(flow.world().annotatorBLogin()), base + "/snapshots/" + first.getBody().get("snapshotId"),
                Map.class).getStatusCode().value()).isEqualTo(404);
    }
}
