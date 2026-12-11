package com.nju.lawarg;

import com.nju.lawarg.support.AbstractFlowIT;
import com.nju.lawarg.support.TestApi;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** 完整流程测试共用：两名标注员提交、指标登记、统一切割与独立提交。 */
abstract class SupportFlows extends AbstractFlowIT {

    record Flow(World world, UUID taskId, UUID segVersionId, List<String> segmentIds,
                String snapshotA, String snapshotB, String relationNodeA, UUID definitionId,
                String proposalA, String proposalB) {
    }

    protected Flow prepareFlow(String prefix, String labelA, String labelB) {
        return prepareFlow(prefix, worldWithText(prefix, "甲".repeat(60)), labelA, labelB);
    }

    protected Flow prepareFlow(String prefix, World world, String labelA, String labelB) {
        Flow flow = prepareUnfrozenFlow(prefix, world, labelA, labelB);
        var result = freeze(login(flow.world().adjudicatorLogin()), flow.taskId(), List.of(flow.snapshotA(), flow.snapshotB()));
        assertThat(result.getStatusCode().value()).as(String.valueOf(result.getBody())).isEqualTo(200);
        return flow;
    }

    protected ResponseEntity<Map> freeze(TestApi.Session adjudicator, UUID taskId, List<String> snapshots) {
        var task = api().get(adjudicator, "/api/v1/tasks/" + taskId, Map.class).getBody();
        return api().postWrite(adjudicator, "/api/v1/tasks/" + taskId + "/comparison-rounds",
                Map.of("snapshotIds", snapshots), revision(task), Map.class);
    }

    protected ResponseEntity<Map> reviewGraph(TestApi.Session adjudicator, UUID taskId, UUID segVersionId,
                                               String reason, long revision) {
        return api().postWrite(adjudicator, "/api/v1/tasks/" + taskId + "/graph-confirmation",
                Map.of("reason", reason, "expectedSegVersionId", segVersionId), revision, Map.class);
    }

    protected Flow prepareUnfrozenFlow(String prefix, String labelA, String labelB) {
        return prepareUnfrozenFlow(prefix, worldWithText(prefix, "甲".repeat(60)), labelA, labelB);
    }

    @SuppressWarnings("unchecked")
    private Flow prepareUnfrozenFlow(String prefix, World world, String labelA, String labelB) {
        Map<String, Object> task = createFormalTask(world, prefix + " 流程任务");
        UUID taskId = UUID.fromString(task.get("id").toString());
        List<Map<String, Object>> spans = spans(20, 40, 60);

        saveProposal(world.annotatorALogin(), taskId, spans, 0);
        saveProposal(world.annotatorALogin(), taskId, spans, 1);
        String proposalA = String.valueOf(saveProposal(world.annotatorALogin(), taskId, spans, 2)
                .get("segVersionId"));
        saveProposal(world.annotatorBLogin(), taskId, spans, 0);
        saveProposal(world.annotatorBLogin(), taskId, spans, 1);
        String proposalB = String.valueOf(saveProposal(world.annotatorBLogin(), taskId, spans, 2)
                .get("segVersionId"));

        long revA = ((Number) getProposal(world.annotatorALogin(), taskId).get("revision")).longValue();
        assertThat(submitProposal(world.annotatorALogin(), taskId, revA).getStatusCode().value()).isEqualTo(200);
        long revB = ((Number) getProposal(world.annotatorBLogin(), taskId).get("revision")).longValue();
        assertThat(submitProposal(world.annotatorBLogin(), taskId, revB).getStatusCode().value()).isEqualTo(200);

        UUID definitionId = newMetricDefinition();
        UUID adminId = fixtures.user(uniqueLogin(prefix + "-admin"), "ADMIN");
        confirmMetricDefinition(adminId, definitionId);
        TestApi.Session adjudicator = login(world.adjudicatorLogin());

        ResponseEntity<Map> metric = recordMetric(adjudicator, taskId, definitionId,
                List.of(proposalA, proposalB));
        assertThat(metric.getStatusCode().value()).as(String.valueOf(metric.getBody())).isEqualTo(200);

        ResponseEntity<Map> unified = confirmUnified(adjudicator, taskId, List.of(proposalA, proposalB),
                spans, UUID.fromString(String.valueOf(metric.getBody().get("id"))));
        assertThat(unified.getStatusCode().value()).as(String.valueOf(unified.getBody())).isEqualTo(200);
        UUID segVersionId = UUID.fromString(String.valueOf(unified.getBody().get("unifiedId")));

        Map<String, Object> draftA = getDraft(world.annotatorALogin(), taskId);
        List<Map<String, Object>> segments = (List<Map<String, Object>>) draftA.get("segments");
        List<String> segmentIds = new ArrayList<>();
        for (var segment : segments) {
            segmentIds.add(String.valueOf(segment.get("segmentId")));
        }
        assertThat(segmentIds).hasSize(3);
        String relationNode = UUID.randomUUID().toString();

        String snapshotA = labelAndSubmit(world.annotatorALogin(), taskId, segVersionId,
                segmentIds, labelA, relationNode);
        String snapshotB = labelAndSubmit(world.annotatorBLogin(), taskId, segVersionId,
                segmentIds, labelB, UUID.randomUUID().toString());
        return new Flow(world, taskId, segVersionId, segmentIds, snapshotA, snapshotB,
                relationNode, definitionId, proposalA, proposalB);
    }

    @SuppressWarnings("unchecked")
    private String labelAndSubmit(String login, UUID taskId, UUID segVersionId, List<String> segmentIds,
                                  String firstLabel, String relationNode) {
        List<Map<String, Object>> elements = new ArrayList<>();
        elements.add(Map.of("segmentId", segmentIds.get(0), "labelCode", firstLabel));
        elements.add(Map.of("segmentId", segmentIds.get(1), "labelCode", "SM"));
        elements.add(Map.of("segmentId", segmentIds.get(2), "labelCode", "GM-L"));
        List<Map<String, Object>> relations = List.of(relation(relationNode, "S",
                List.of(argSegment(segmentIds.get(0)), argSegment(segmentIds.get(1)))));
        ResponseEntity<Map> saved = saveDraft(login, taskId, elements, relations,
                List.of(relationNode), 0);
        assertThat(saved.getStatusCode().value()).as(String.valueOf(saved.getBody())).isEqualTo(200);
        long revision = ((Number) saved.getBody().get("revision")).longValue();
        ResponseEntity<Map> submitted = submitAnnotation(login, taskId, revision, segVersionId);
        assertThat(submitted.getStatusCode().value()).as(String.valueOf(submitted.getBody())).isEqualTo(200);
        return String.valueOf(submitted.getBody().get("snapshotId"));
    }

    @SuppressWarnings("unchecked")
    protected Map<String, Object> adjudicationDraft(TestApi.Session adjudicator, UUID taskId) {
        ResponseEntity<Map> response = api().get(adjudicator,
                "/api/v1/tasks/" + taskId + "/adjudication-draft", Map.class);
        assertThat(response.getStatusCode().value()).as(String.valueOf(response.getBody())).isEqualTo(200);
        return response.getBody();
    }

    @SuppressWarnings("unchecked")
    protected ResponseEntity<Map> decide(TestApi.Session adjudicator, UUID taskId, Map<String, Object> body) {
        Map<String, Object> request = new java.util.LinkedHashMap<>(body);
        var current = adjudicationDraft(adjudicator, taskId);
        request.putIfAbsent("expectedSegVersionId", current.get("segVersionId"));
        long revision = request.remove("expectedRevision") instanceof Number provided
                ? provided.longValue() : revision(current);
        Object providedKey = request.remove("operationId");
        UUID operation = providedKey == null ? UUID.randomUUID() : UUID.fromString(providedKey.toString());
        return api().postWrite(adjudicator, "/api/v1/tasks/" + taskId + "/decisions", request, revision, operation, Map.class);
    }

    @SuppressWarnings("unchecked")
    protected Map<String, Object> adoptElement(TestApi.Session adjudicator, UUID taskId,
                                               String snapshotId, String segmentId, String reason) {
        return decide(adjudicator, taskId, Map.of(
                "targetKind", "ELEMENT",
                "targetKey", segmentId,
                "sourceSnapshotId", snapshotId,
                "sourceItemId", segmentId,
                "action", "ADOPT",
                "reason", reason)).getBody();
    }

    @SuppressWarnings("unchecked")
    protected ResponseEntity<Map> finalizeTask(TestApi.Session adjudicator, UUID taskId,
                                               long revision, boolean graphConfirmed) {
        return api().postWrite(adjudicator, "/api/v1/tasks/" + taskId + "/finalizations", Map.of(
                "graphConfirmed", graphConfirmed,
                "segVersionId", adjudicationDraft(adjudicator, taskId).get("segVersionId")), revision, Map.class);
    }

    protected long revision(Map<String, Object> draft) {
        return ((Number) draft.get("revision")).longValue();
    }
}
