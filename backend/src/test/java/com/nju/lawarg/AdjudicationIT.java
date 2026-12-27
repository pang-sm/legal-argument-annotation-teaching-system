package com.nju.lawarg;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.support.TestApi;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AdjudicationIT extends SupportFlows {

    @Test
    void missingDraftReturnsNullMarkerAndInitializationTagBeforeAndAfterConfirmingCut() {
        var world = world("uninitialized-adjudication");
        UUID task = UUID.fromString(createFormalTask(world, "待建立裁定草稿").get("id").toString());
        var adjudicator = login(world.adjudicatorLogin());
        var uncut = api().get(adjudicator, "/api/v1/tasks/" + task + "/adjudication-draft", JsonNode.class);
        assertThat(uncut.getStatusCode().value()).isEqualTo(200);
        assertThat(uncut.getHeaders().getETag()).isEqualTo("\"0\"");
        assertThat(uncut.getBody().has("draft")).isTrue();
        assertThat(uncut.getBody().path("draft").isNull()).isTrue();
        assertThat(uncut.getBody().path("guideVersionId").asText()).isEqualTo(world.guideId().toString());
        assertThat(api().get(login(world.annotatorALogin()),
                "/api/v1/tasks/" + task + "/adjudication-draft", Map.class).getStatusCode().value()).isEqualTo(403);

        var flow = prepareUnfrozenFlow("empty-adjudication-on-cut", "SF", "SF");
        var cut = api().get(login(flow.world().adjudicatorLogin()),
                "/api/v1/tasks/" + flow.taskId() + "/adjudication-draft", JsonNode.class);
        assertThat(cut.getStatusCode().value()).isEqualTo(200);
        assertThat(cut.getHeaders().getETag()).isEqualTo("\"0\"");
        assertThat(cut.getBody().path("draft").isNull()).isTrue();
        assertThat(cut.getBody().path("segVersionId").asText()).isEqualTo(flow.segVersionId().toString());
    }

    @Test
    void adjudicationWritesRejectLegacyJsonConditionsEvenWithMatchingHeaders() {
        var flow = prepareFlow("adjudication-header-only", "SF", "SF");
        var actor = login(flow.world().adjudicatorLogin());
        String task = "/api/v1/tasks/" + flow.taskId();
        var draft = adoptElement(actor, flow.taskId(), flow.snapshotA(), flow.segmentIds().getFirst(), "核验旧条件字段");
        long revision = revision(draft);
        String decisionId = ((Map<?, ?>) ((List<?>) draft.get("decisions")).getFirst()).get("id").toString();
        var issue = api().postWrite(actor, task + "/review-issues",
                Map.of("question", "需复核", "segVersionId", flow.segVersionId()), null, Map.class);
        assertThat(issue.getStatusCode().value()).isEqualTo(200);
        String opinion = "/api/v1/review-issues/" + issue.getBody().get("id") + "/opinion";
        UUID key = UUID.randomUUID();
        var finalization = com.nju.lawarg.common.Json.object();
        finalization.put("segVersionId", flow.segVersionId().toString());
        finalization.put("graphConfirmed", true);
        finalization.putNull("draftRevision");

        assertThat(api().postWrite(actor, task + "/decisions", Map.of(
                "targetKind", "ELEMENT", "targetKey", flow.segmentIds().getFirst(), "action", "ADOPT",
                "sourceSnapshotId", flow.snapshotA(), "sourceItemId", flow.segmentIds().getFirst(),
                "reason", "旧版修订号", "segVersionId", flow.segVersionId(), "expectedRevision", revision),
                revision, key, Map.class).getStatusCode().value()).isEqualTo(400);
        assertThat(api().postWrite(actor, "/api/v1/decisions/" + decisionId + "/revoke",
                Map.of("reason", "旧版幂等键", "operationId", key), revision, key, Map.class)
                .getStatusCode().value()).isEqualTo(400);
        assertThat(api().postWrite(actor, task + "/review-issues",
                Map.of("question", "重复记录", "segVersionId", flow.segVersionId(), "operationId", key),
                null, key, Map.class).getStatusCode().value()).isEqualTo(400);
        assertThat(api().postWrite(actor, opinion,
                Map.of("opinion", "真实复核意见", "confirmedPerson", "复核者", "evidence", "检查记录", "expectedRevision", 0),
                0L, key, Map.class).getStatusCode().value()).isEqualTo(400);
        assertThat(api().postWrite(actor, task + "/finalizations", finalization, revision, key, Map.class)
                .getStatusCode().value()).isEqualTo(400);
        assertThat(revision(adjudicationDraft(actor, flow.taskId()))).isEqualTo(revision);
    }

    @Test
    void elementAdoptionCannotSilentlyReplaceTheRequestedSourceItem() {
        var flow = prepareFlow("element-source", "SF", "SM");
        var actor = login(flow.world().adjudicatorLogin());
        var before = adjudicationDraft(actor, flow.taskId());
        var response = decide(actor, flow.taskId(), Map.of(
                "targetKind", "ELEMENT", "action", "ADOPT", "targetKey", flow.segmentIds().get(0),
                "sourceSnapshotId", flow.snapshotA(), "sourceItemId", flow.segmentIds().get(1),
                "reason", "核对第二个片段的标注"));

        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody().get("code")).isEqualTo("ELEMENT_TARGET_MISMATCH");
        var after = adjudicationDraft(actor, flow.taskId());
        assertThat(revision(after)).isEqualTo(revision(before));
        assertThat((List<?>) after.get("decisions")).isEmpty();
    }

    @Test
    void nonBreakingSpacesCannotBeUsedAsAnExclusionReason() {
        var flow = prepareFlow("blank-reason", "SF", "SM");
        var actor = login(flow.world().adjudicatorLogin());
        var before = adjudicationDraft(actor, flow.taskId());
        var target = (Map<?, ?>) ((List<?>) before.get("relationTargets")).getFirst();
        var response = decide(actor, flow.taskId(), Map.of(
                "targetKind", "RELATION", "action", "EXCLUDE", "targetKey", target.get("targetKey"),
                "sourceSnapshotId", flow.snapshotA(), "sourceItemId", flow.relationNodeA(),
                "reason", " \t\u00a0\u202f\u3000"));

        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody().get("code")).isEqualTo("MISSING_REASON");
        assertThat(revision(adjudicationDraft(actor, flow.taskId()))).isEqualTo(revision(before));
    }

    private record Finalized(Flow flow, TestApi.Session adjudicator, String finalSnapshotId, long revision) {
    }

    private Map<String, Object> adoptAll(Flow flow, TestApi.Session adjudicator, String snapshotId) {
        Map<String, Object> draft = adjudicationDraft(adjudicator, flow.taskId());
        for (String segmentId : flow.segmentIds()) {
            draft = adoptElement(adjudicator, flow.taskId(), snapshotId, segmentId, "采纳该标注员的要素类型");
        }
        ResponseEntity<Map> relation = decide(adjudicator, flow.taskId(), Map.of(
                "targetKind", "RELATION",
                "sourceSnapshotId", snapshotId,
                "sourceItemId", flow.relationNodeA(),
                "action", "ADOPT",
                "reason", "采纳该标注员的支持关系"));
        assertThat(relation.getStatusCode().value()).as(String.valueOf(relation.getBody())).isEqualTo(200);
        return relation.getBody();
    }

    private Finalized finalizeAllAdopted(String prefix) {
        Flow flow = prepareFlow(prefix, "SF", "SM");
        TestApi.Session adjudicator = login(flow.world().adjudicatorLogin());
        Map<String, Object> draft = adoptAll(flow, adjudicator, flow.snapshotA());
        long revision = revision(draft);
        ResponseEntity<Map> graph = reviewGraph(adjudicator, flow.taskId(), flow.segVersionId(),
                "已核对节点、符号、连线与表达式一致性", revision);
        assertThat(graph.getStatusCode().value()).isEqualTo(200);
        Map<String, Object> afterGraph = adjudicationDraft(adjudicator, flow.taskId());
        ResponseEntity<Map> finalized = finalizeTask(adjudicator, flow.taskId(), revision(afterGraph), true);
        assertThat(finalized.getStatusCode().value()).as(String.valueOf(finalized.getBody())).isEqualTo(200);
        return new Finalized(flow, adjudicator, String.valueOf(finalized.getBody().get("finalSnapshotId")),
                revision);
    }

    @Test
    void comparisonReportsRealDifferencesFromActualSubmissions() {
        Flow flow = prepareFlow("cmp", "SF", "SM");
        TestApi.Session adjudicator = login(flow.world().adjudicatorLogin());
        ResponseEntity<Map> response = api().post(adjudicator,
                "/api/v1/tasks/" + flow.taskId() + "/comparisons",
                Map.of("snapshotIds", List.of(flow.snapshotA(), flow.snapshotB())), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        List<Map<String, Object>> submissions = (List<Map<String, Object>>) response.getBody().get("submissions");
        assertThat(submissions).hasSize(2);
        List<Map<String, Object>> differences = (List<Map<String, Object>>) response.getBody().get("differences");
        assertThat(differences).hasSize(1);
        Map<String, Object> report = (Map<String, Object>) differences.get(0).get("report");
        List<Map<String, Object>> elementDiffs = (List<Map<String, Object>>) report.get("elementDiffs");
        assertThat(elementDiffs).hasSize(1);
        assertThat(elementDiffs.get(0).get("kind")).isEqualTo("DIFFERENT");
        assertThat(report.get("sameSegmentation")).isEqualTo(true);
    }

    @Test
    void finalizationRequiresGraphConfirmationAndAllItems() {
        Flow flow = prepareFlow("final-gate", "SF", "SM");
        TestApi.Session adjudicator = login(flow.world().adjudicatorLogin());
        Map<String, Object> draft = adoptAll(flow, adjudicator, flow.snapshotA());
        ResponseEntity<Map> noGraph = finalizeTask(adjudicator, flow.taskId(), revision(draft), false);
        assertThat(noGraph.getStatusCode().value()).isEqualTo(409);
        assertThat(noGraph.getBody().get("code")).isEqualTo("GRAPH_NOT_CONFIRMED");

        Flow partialFlow = prepareFlow("final-gate2", "SF", "SM");
        TestApi.Session partialAdjudicator = login(partialFlow.world().adjudicatorLogin());
        adoptElement(partialAdjudicator, partialFlow.taskId(), partialFlow.snapshotA(),
                partialFlow.segmentIds().get(0), "只采纳一个要素");
        reviewGraph(partialAdjudicator, partialFlow.taskId(), partialFlow.segVersionId(),
                "复核图示", revision(adjudicationDraft(partialAdjudicator, partialFlow.taskId())));
        Map<String, Object> partial = adjudicationDraft(partialAdjudicator, partialFlow.taskId());
        ResponseEntity<Map> incomplete = finalizeTask(partialAdjudicator, partialFlow.taskId(),
                revision(partial), true);
        assertThat(incomplete.getStatusCode().value()).isEqualTo(422);
        assertThat(incomplete.getBody().get("code")).isEqualTo("INCOMPLETE_ANNOTATION");
    }

    @Test
    void pendingReviewBlocksFinalConfirmation() {
        Flow flow = prepareFlow("review", "SF", "SF");
        TestApi.Session adjudicator = login(flow.world().adjudicatorLogin());
        adoptAll(flow, adjudicator, flow.snapshotA());
        reviewGraph(adjudicator, flow.taskId(), flow.segVersionId(),
                "复核图示", revision(adjudicationDraft(adjudicator, flow.taskId())));
        Map<String, Object> draft = adjudicationDraft(adjudicator, flow.taskId());
        var blankQuestion = api().postWrite(adjudicator,
                "/api/v1/tasks/" + flow.taskId() + "/review-issues",
                Map.of("question", "\u00a0\u202f", "segVersionId", flow.segVersionId()), null, Map.class);
        assertThat(blankQuestion.getStatusCode().value()).isEqualTo(422);
        assertThat(blankQuestion.getBody()).containsEntry("code", "MISSING_QUESTION");
        ResponseEntity<Map> issue = api().postWrite(adjudicator,
                "/api/v1/tasks/" + flow.taskId() + "/review-issues",
                Map.of("objectRef", Map.of("segmentId", flow.segmentIds().get(0)),
                        "question", "该片段是否属于争议焦点？", "segVersionId", flow.segVersionId()), null, Map.class);
        assertThat(issue.getStatusCode().value()).isEqualTo(200);

        ResponseEntity<Map> blocked = finalizeTask(adjudicator, flow.taskId(), revision(draft), true);
        assertThat(blocked.getStatusCode().value()).isEqualTo(409);
        assertThat(blocked.getBody().get("code")).isEqualTo("PENDING_REVIEWS");

        String opinionPath = "/api/v1/review-issues/" + issue.getBody().get("id") + "/opinion";
        assertThat(api().post(adjudicator, opinionPath, Map.of(), Map.class).getStatusCode().value()).isEqualTo(428);

        // 缺实际意见不得标记为已解决
        ResponseEntity<Map> missing = api().postWrite(adjudicator,
                opinionPath,
                Map.of("opinion", "", "confirmedPerson", "", "evidence", ""), 0L, Map.class);
        assertThat(missing.getStatusCode().value()).isEqualTo(422);

        for (var field : List.of("opinion", "confirmedPerson", "evidence")) {
            var fields = new java.util.HashMap<>(Map.of(
                    "opinion", "保留原标注", "confirmedPerson", "合成复核人", "evidence", "复核记录"));
            fields.put(field, "\u00a0\u202f");
            var empty = api().postWrite(adjudicator, opinionPath, fields, 0L, Map.class);
            assertThat(empty.getStatusCode().value()).as(field).isEqualTo(422);
            assertThat(empty.getBody().get("code")).isEqualTo("REVIEW_INCOMPLETE");
        }
        assertThat(finalizeTask(adjudicator, flow.taskId(), revision(draft), true).getBody())
                .containsEntry("code", "PENDING_REVIEWS");

        ResponseEntity<Map> resolved = api().postWrite(adjudicator,
                opinionPath,
                Map.of("opinion", "该片段是法院对争议的概括，应标 IS",
                        "confirmedPerson", "由项目负责人线下确认",
                        "evidence", "指南 §4.1 争议焦点示例"), 0L, Map.class);
        assertThat(resolved.getStatusCode().value()).isEqualTo(200);
        assertThat(resolved.getBody().get("state")).isEqualTo("RESOLVED");
    }

    @Test
    void revokingDecisionRemovesItFromFinalDraftWithoutDeletingHistory() {
        Flow flow = prepareFlow("revoke", "SF", "SF");
        TestApi.Session adjudicator = login(flow.world().adjudicatorLogin());
        Map<String, Object> draft = adoptAll(flow, adjudicator, flow.snapshotA());
        List<Map<String, Object>> decisions = (List<Map<String, Object>>) draft.get("decisions");
        assertThat(decisions).hasSize(4);
        String firstDecision = String.valueOf(decisions.get(0).get("id"));

        ResponseEntity<Map> revoked = api().postWrite(adjudicator,
                "/api/v1/decisions/" + firstDecision + "/revoke",
                Map.of("reason", "撤销该要素裁定，待重新核对"), revision(draft), Map.class);
        assertThat(revoked.getStatusCode().value()).isEqualTo(200);
        List<Map<String, Object>> after = (List<Map<String, Object>>) revoked.getBody().get("decisions");
        assertThat(after).hasSizeGreaterThan(decisions.size());
        assertThat(after.stream().anyMatch(d -> "REVOKE".equals(d.get("action")))).isTrue();
        assertThat((List<?>) revoked.getBody().get("elements")).hasSize(2);
    }

    @Test
    void finalResultKeepsPersonalSubmissionsIntact() {
        Finalized finalized = finalizeAllAdopted("final");
        Flow flow = finalized.flow();
        Integer personal = jdbc.queryForObject("select count(*) from annotation_snapshot "
                + "where task_id = ? and source_kind = 'PERSONAL'", Integer.class, flow.taskId());
        Integer finals = jdbc.queryForObject("select count(*) from annotation_snapshot "
                + "where task_id = ? and source_kind = 'FINAL'", Integer.class, flow.taskId());
        assertThat(personal).isEqualTo(2);
        assertThat(finals).isEqualTo(1);

        Integer mapped = jdbc.queryForObject("select count(*) from final_snapshot_decision "
                + "where final_snapshot_id = ?", Integer.class, UUID.fromString(finalized.finalSnapshotId()));
        assertThat(mapped).isEqualTo(4);

        Map<?, ?> task = api().get(finalized.adjudicator(), "/api/v1/tasks/" + flow.taskId(), Map.class)
                .getBody();
        assertThat(task.get("currentFinalId")).isEqualTo(finalized.finalSnapshotId());
        assertThat(task.get("finalExists")).isEqualTo(true);
    }

    @Test
    void newDecisionMakesPreviousFinalResultHistorical() {
        Finalized finalized = finalizeAllAdopted("stale-final");
        Flow flow = finalized.flow();
        decide(finalized.adjudicator(), flow.taskId(), Map.of(
                "targetKind", "ELEMENT",
                "targetKey", flow.segmentIds().get(0),
                "action", "RELABEL",
                "newValue", Map.of("labelCode", "GF"),
                "reason", "重新认定为一般事实判断",
                "expectedRevision", revision(adjudicationDraft(finalized.adjudicator(), flow.taskId()))));

        ResponseEntity<Map> export = api().post(finalized.adjudicator(),
                "/api/v1/tasks/" + flow.taskId() + "/exports",
                Map.of("snapshotId", finalized.finalSnapshotId(), "format", "JSON"), Map.class);
        assertThat(export.getStatusCode().value()).isEqualTo(409);
        assertThat(export.getBody().get("code")).isEqualTo("STALE_RESULT");
    }

    @Test
    void nonAdjudicatorCannotReadOtherSubmissions() {
        Flow flow = prepareFlow("adj-perm", "SF", "SF");
        ResponseEntity<Map> response = api().get(login(flow.world().annotatorALogin()),
                "/api/v1/tasks/" + flow.taskId() + "/snapshots/" + flow.snapshotB(), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(404);
    }
}
