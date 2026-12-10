package com.nju.lawarg;

import com.nju.lawarg.support.TestApi;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ExportIT extends SupportFlows {

    private record Finalized(Flow flow, TestApi.Session adjudicator, String finalSnapshotId) {
    }

    private Finalized finalizeFlow(String prefix) {
        Flow flow = prepareFlow(prefix, "SF", "SF");
        TestApi.Session adjudicator = login(flow.world().adjudicatorLogin());
        for (String segmentId : flow.segmentIds()) {
            adoptElement(adjudicator, flow.taskId(), flow.snapshotA(), segmentId, "采纳要素标注");
        }
        decide(adjudicator, flow.taskId(), Map.of(
                "targetKind", "RELATION",
                "sourceSnapshotId", flow.snapshotA(),
                "sourceItemId", flow.relationNodeA(),
                "action", "ADOPT",
                "reason", "采纳支持关系"));
        api().post(adjudicator, "/api/v1/tasks/" + flow.taskId() + "/graph-confirmation",
                Map.of("reason", "复核最终论证图", "expectedRevision", revision(adjudicationDraft(adjudicator, flow.taskId())), "expectedSegVersionId", flow.segVersionId()), Map.class);
        Map<String, Object> draft = adjudicationDraft(adjudicator, flow.taskId());
        ResponseEntity<Map> finalized = finalizeTask(adjudicator, flow.taskId(), revision(draft), true);
        assertThat(finalized.getStatusCode().value()).as(String.valueOf(finalized.getBody())).isEqualTo(200);
        return new Finalized(flow, adjudicator,
                String.valueOf(finalized.getBody().get("finalSnapshotId")));
    }

    @Test
    void resultJsonAndSvgShareTheSameStructure() {
        Finalized finalized = finalizeFlow("export");
        Map<?, ?> body = api().get(finalized.adjudicator(),
                "/api/v1/tasks/" + finalized.flow().taskId() + "/results/" + finalized.finalSnapshotId(),
                Map.class).getBody();

        Map<?, ?> result = (Map<?, ?>) body.get("result");
        assertThat(result.get("schemaVersion")).isEqualTo("1.0");
        assertThat(result.get("offsetUnit")).isEqualTo("UNICODE_CODE_POINT");
        assertThat((List<?>) result.get("elements")).hasSize(3);
        assertThat((List<?>) result.get("relationNodes")).hasSize(1);
        assertThat((List<?>) result.get("roots")).hasSize(1);
        assertThat((List<?>) result.get("expressions")).hasSize(1);

        Map<?, ?> provenance = (Map<?, ?>) result.get("provenance");
        assertThat(provenance.get("sourceKind")).isEqualTo("FINAL");
        assertThat(provenance.get("snapshotId")).isEqualTo(finalized.finalSnapshotId());

        String svg = String.valueOf(body.get("svg"));
        assertThat(svg).contains("<svg");
        // 图中只画参与关系的命题，未参与关系的片段不出现在图上
        assertThat(svg).contains(finalized.flow().segmentIds().get(0))
                .contains(finalized.flow().segmentIds().get(1));
        assertThat(svg).contains("P1").contains("P2");
        Map<?, ?> relation = (Map<?, ?>) ((List<?>) result.get("relationNodes")).get(0);
        assertThat(svg).contains(String.valueOf(relation.get("id")));
    }

    @Test
    void jsonAndSvgExportProduceDownloadableFiles() {
        Finalized finalized = finalizeFlow("download");
        ResponseEntity<Map> jsonExport = api().post(finalized.adjudicator(),
                "/api/v1/tasks/" + finalized.flow().taskId() + "/exports",
                Map.of("snapshotId", finalized.finalSnapshotId(), "format", "JSON"), Map.class);
        assertThat(jsonExport.getStatusCode().value()).isEqualTo(201);
        String jsonFileId = String.valueOf(jsonExport.getBody().get("fileId"));
        byte[] jsonBytes = api().get(finalized.adjudicator(),
                "/api/v1/files/" + jsonFileId + "/download", byte[].class).getBody();
        String json = new String(jsonBytes, StandardCharsets.UTF_8);
        assertThat(json).contains("\"schemaVersion\"").contains("\"relationNodes\"");

        ResponseEntity<Map> svgExport = api().post(finalized.adjudicator(),
                "/api/v1/tasks/" + finalized.flow().taskId() + "/exports",
                Map.of("snapshotId", finalized.finalSnapshotId(), "format", "SVG"), Map.class);
        assertThat(svgExport.getStatusCode().value()).isEqualTo(201);
        String svgFileId = String.valueOf(svgExport.getBody().get("fileId"));
        byte[] svgBytes = api().get(finalized.adjudicator(),
                "/api/v1/files/" + svgFileId + "/download", byte[].class).getBody();
        String svg = new String(svgBytes, StandardCharsets.UTF_8);
        assertThat(svg).startsWith("<?xml").contains("<svg");
    }

    @Test
    void unsupportedFormatIsRejectedWithoutRecordingFakeExport() {
        Finalized finalized = finalizeFlow("unsupported");
        ResponseEntity<Map> response = api().post(finalized.adjudicator(),
                "/api/v1/tasks/" + finalized.flow().taskId() + "/exports",
                Map.of("snapshotId", finalized.finalSnapshotId(), "format", "XLSX"), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(415);
        assertThat(response.getBody().get("code")).isEqualTo("UNSUPPORTED_FORMAT");

        Integer records = jdbc.queryForObject("select count(*) from export_record where task_id = ?",
                Integer.class, finalized.flow().taskId());
        assertThat(records).isZero();
    }

    @Test
    void exportingStaleResultIsRejectedWithoutSuccessFile() {
        Finalized finalized = finalizeFlow("stale-export");
        // 新增决定使旧最终结果退出有效状态
        api().post(finalized.adjudicator(), "/api/v1/tasks/" + finalized.flow().taskId() + "/decisions",
                Map.of("targetKind", "ELEMENT", "targetKey", finalized.flow().segmentIds().get(0),
                        "action", "RELABEL", "newValue", Map.of("labelCode", "GF"),
                        "reason", "重新标注"), Map.class);
        ResponseEntity<Map> response = api().post(finalized.adjudicator(),
                "/api/v1/tasks/" + finalized.flow().taskId() + "/exports",
                Map.of("snapshotId", finalized.finalSnapshotId(), "format", "JSON"), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody().get("code")).isEqualTo("STALE_RESULT");
        Integer success = jdbc.queryForObject("select count(*) from export_record where task_id = ? "
                + "and state = 'SUCCESS'", Integer.class, finalized.flow().taskId());
        assertThat(success).isZero();
        Integer failed = jdbc.queryForObject("select count(*) from export_record where task_id = ? "
                + "and state = 'FAILED'", Integer.class, finalized.flow().taskId());
        assertThat(failed).isEqualTo(1);
    }

    @Test
    void resultWithoutRelationsExportsEmptyRootsButNoSvg() {
        Flow flow = prepareFlow("norel", "SF", "SF");
        TestApi.Session adjudicator = login(flow.world().adjudicatorLogin());
        // 只采纳要素，不采纳任何关系
        for (String segmentId : flow.segmentIds()) {
            adoptElement(adjudicator, flow.taskId(), flow.snapshotA(), segmentId, "采纳要素");
        }
        api().post(adjudicator, "/api/v1/tasks/" + flow.taskId() + "/graph-confirmation",
                Map.of("reason", "复核", "expectedRevision", revision(adjudicationDraft(adjudicator, flow.taskId())), "expectedSegVersionId", flow.segVersionId()), Map.class);
        Map<String, Object> draft = adjudicationDraft(adjudicator, flow.taskId());
        ResponseEntity<Map> finalize = finalizeTask(adjudicator, flow.taskId(), revision(draft), true);
        assertThat(finalize.getStatusCode().value()).as(String.valueOf(finalize.getBody())).isEqualTo(200);
        String finalId = String.valueOf(finalize.getBody().get("finalSnapshotId"));

        Map<?, ?> body = api().get(adjudicator,
                "/api/v1/tasks/" + flow.taskId() + "/results/" + finalId, Map.class).getBody();
        Map<?, ?> result = (Map<?, ?>) body.get("result");
        assertThat((List<?>) result.get("relationNodes")).isEmpty();
        assertThat((List<?>) result.get("roots")).isEmpty();
        assertThat(String.valueOf(body.get("svg"))).isBlank();

        ResponseEntity<Map> svgResult = api().get(adjudicator,
                "/api/v1/tasks/" + flow.taskId() + "/results/" + finalId + "/svg", Map.class);
        assertThat(svgResult.getStatusCode().value()).isEqualTo(422);
        assertThat(svgResult.getBody().get("code")).isEqualTo("NO_GRAPH");

        ResponseEntity<Map> jsonExport = api().post(adjudicator,
                "/api/v1/tasks/" + flow.taskId() + "/exports",
                Map.of("snapshotId", finalId, "format", "JSON"), Map.class);
        assertThat(jsonExport.getStatusCode().value()).isEqualTo(201);

        ResponseEntity<Map> svgExport = api().post(adjudicator,
                "/api/v1/tasks/" + flow.taskId() + "/exports",
                Map.of("snapshotId", finalId, "format", "SVG"), Map.class);
        assertThat(svgExport.getStatusCode().value()).isEqualTo(422);
        assertThat(svgExport.getBody().get("code")).isEqualTo("NO_GRAPH");
    }

    @Test
    void taskWithoutAnySubmissionCannotBeFinalizedOrExported() {
        World world = world("empty-export");
        Map<String, Object> task = createFormalTask(world, "空任务");
        UUID taskId = UUID.fromString(task.get("id").toString());
        TestApi.Session adjudicator = login(world.adjudicatorLogin());
        ResponseEntity<Map> response = api().post(adjudicator,
                "/api/v1/tasks/" + taskId + "/exports",
                Map.of("snapshotId", UUID.randomUUID().toString(), "format", "JSON"), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(404);
    }
}
