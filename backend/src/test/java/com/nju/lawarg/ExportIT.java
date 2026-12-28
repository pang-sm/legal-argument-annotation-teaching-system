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
        reviewGraph(adjudicator, flow.taskId(), flow.segVersionId(),
                "复核最终论证图", revision(adjudicationDraft(adjudicator, flow.taskId())));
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
        String support = String.valueOf(relation.get("id"));
        assertThat(svg).contains(support, "marker-end=\"url(#arrow)\"");
        var graph = com.nju.lawarg.common.Json.mapper().valueToTree(body.get("graph"));
        assertThat(graph.path("edges")).anySatisfy(edge -> {
            assertThat(edge.path("from").asText()).isEqualTo(support);
            assertThat(edge.path("to").asText()).isEqualTo(finalized.flow().segmentIds().get(1));
            assertThat(edge.path("arrow").asBoolean()).isTrue();
        });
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
        var exported = com.nju.lawarg.common.Json.readTree(json);
        assertThat(exported.at("/provenance/decisions").toString()).contains(finalized.flow().snapshotA());
        assertThat(svg).contains(exported.at("/documentRevision/revisionId").asText(),
                exported.at("/reasonScope/scopeId").asText(), exported.at("/segmentation/segVersionId").asText(),
                exported.at("/guide/versionId").asText(), finalized.finalSnapshotId(),
                exported.at("/provenance/contentHash").asText());
        assertThat(jsonExport.getBody().get("contentHash")).isEqualTo(com.nju.lawarg.common.Hashes.sha256(jsonBytes));
        assertThat(svgExport.getBody().get("contentHash")).isEqualTo(com.nju.lawarg.common.Hashes.sha256(svgBytes));
    }

    @Test
    void archivedFinalKeepsItsSourcesAndOnlyTheReplacementCanBeExported() {
        Finalized first = finalizeFlow("archive");
        Flow flow = first.flow();
        String task = "/api/v1/tasks/" + flow.taskId();
        String result = task + "/results/" + first.finalSnapshotId();
        var actor = first.adjudicator();
        var oldJson = api().post(actor, task + "/exports",
                Map.of("snapshotId", first.finalSnapshotId(), "format", "JSON"), Map.class);
        assertThat(oldJson.getStatusCode().value()).isEqualTo(201);

        var reader = login(flow.world().annotatorBLogin());
        assertThat(api().get(reader, "/api/v1/files/" + oldJson.getBody().get("fileId") + "/download", String.class)
                .getStatusCode().value()).isEqualTo(403);
        assertThat((List<?>) api().get(reader, task + "/exports", Map.class).getBody().get("items")).isEmpty();
        var limited = api().get(reader, result, Map.class).getBody();
        assertThat(com.nju.lawarg.common.Json.mapper().valueToTree(limited).at("/result/provenance/decisions").isMissingNode()).isTrue();

        var review = api().postWrite(actor, task + "/review-issues",
                Map.of("objectRef", Map.of("segmentId", flow.segmentIds().get(0)), "question", "核对该命题",
                        "segVersionId", flow.segVersionId()), null, Map.class);
        var opinion = api().postWrite(actor, "/api/v1/review-issues/" + review.getBody().get("id") + "/opinion",
                Map.of("opinion", "保留原标注", "confirmedPerson", "测试专家", "evidence", "测试复核记录"), 0L, Map.class);
        assertThat(opinion.getStatusCode().is2xxSuccessful()).isTrue();
        // 再次人工最终确认，即使尚无结构改动，也只能保留一个当前最终版本。
        var next = finalizeTask(actor, flow.taskId(), revision(adjudicationDraft(actor, flow.taskId())), true);
        assertThat(next.getStatusCode().is2xxSuccessful()).isTrue();
        String replacement = String.valueOf(next.getBody().get("finalSnapshotId"));
        assertThat(replacement).isNotEqualTo(first.finalSnapshotId());

        var old = api().get(actor, result, Map.class).getBody();
        assertThat(old.get("valid")).isEqualTo(false);
        var history = com.nju.lawarg.common.Json.mapper().valueToTree(old.get("result"));
        assertThat(history.at("/validity/replacementSnapshotId").asText()).isEqualTo(replacement);
        assertThat(history.at("/validity/reasonCode").asText()).isEqualTo("FINAL_REPLACED");
        assertThat(history.at("/provenance/reviews").size()).isZero();
        assertThat(history.at("/reasonScope/scopeId").asText()).isEqualTo(flow.world().scopeId().toString());
        assertThat(history.at("/documentRevision/revisionId").asText()).isNotBlank();
        assertThat(history.at("/document/documentId").asText()).isNotBlank();
        assertThat(history.at("/document/caseMetadata").isObject()).isTrue();
        assertThat(history.at("/segmentation/contentHash").asText()).hasSize(64);
        var proposals = history.at("/segmentation/proposalSources");
        assertThat(proposals.size()).isEqualTo(2);
        assertThat(proposals.toString()).contains(flow.proposalA(), flow.proposalB(), flow.world().guideId().toString());
        assertThat(proposals.get(0).path("contentHash").asText()).hasSize(64);
        assertThat(history.at("/provenance/finalizedBy").asText()).isEqualTo(flow.world().adjudicatorId().toString());
        assertThat(history.at("/provenance/decisions").toString())
                .contains(flow.snapshotA(), flow.relationNodeA(), flow.world().annotatorAId().toString(), "CONFIRM_GRAPH")
                .doesNotContain(flow.snapshotB());
        var latest = api().get(actor, task + "/results/" + replacement, Map.class).getBody();
        var evidence = com.nju.lawarg.common.Json.mapper().valueToTree(latest.get("result"));
        assertThat(evidence.at("/provenance/reviews/0/confirmedPerson").asText()).isEqualTo("测试专家");
        assertThat(evidence.at("/provenance/previousFinalSnapshotId").asText()).isEqualTo(first.finalSnapshotId());
        assertThat(api().get(actor, task + "/snapshots", List.class).getBody().toString())
                .contains(first.finalSnapshotId(), replacement);
        assertThat(api().get(login(flow.world().annotatorBLogin()), task + "/snapshots", List.class)
                .getBody().toString()).doesNotContain(flow.snapshotA());
        for (String format : List.of("JSON", "SVG")) {
            assertThat(api().post(actor, task + "/exports", Map.of("snapshotId", first.finalSnapshotId(), "format", format),
                    Map.class).getStatusCode().value()).isEqualTo(409);
        }
        assertThat(api().get(actor, result + "/svg", String.class).getStatusCode().value()).isEqualTo(409);
        assertThat(api().get(actor, result + "/json", String.class).getStatusCode().value()).isEqualTo(409);
        byte[] bytes = api().get(actor, "/api/v1/files/" + oldJson.getBody().get("fileId") + "/download", byte[].class).getBody();
        assertThat(new String(bytes, StandardCharsets.UTF_8)).contains(flow.snapshotA()).doesNotContain(replacement, "测试专家");
        List<Map<String, Object>> records = (List<Map<String, Object>>) api().get(actor, task + "/exports", Map.class).getBody().get("items");
        assertThat(records).allSatisfy(r -> {
            assertThat(r.get("snapshotId")).isEqualTo(first.finalSnapshotId());
            assertThat(String.valueOf(r.get("createdAt"))).isNotBlank();
            if ("FAILED".equals(r.get("state"))) assertThat(r.get("fileId")).isNull();
        });
    }

    @Test
    void newlyAssignedAnnotatorCannotReadPriorFinalAfterSegmentationChanges() {
        Finalized first = finalizeFlow("history-scope");
        Flow flow = first.flow();
        String task = "/api/v1/tasks/" + flow.taskId();
        var actor = first.adjudicator();
        var exported = api().post(actor, task + "/exports",
                Map.of("snapshotId", first.finalSnapshotId(), "format", "SVG"), Map.class);
        assertThat(exported.getStatusCode().value()).isEqualTo(201);
        var proposals = List.of(flow.proposalA(), flow.proposalB());
        var metric = recordMetric(actor, flow.taskId(), flow.definitionId(), proposals);
        var next = confirmUnified(actor, flow.taskId(), proposals, spans(10, 40, 60),
                UUID.fromString(metric.getBody().get("id").toString()));
        assertThat(next.getStatusCode().value()).as(String.valueOf(next.getBody())).isEqualTo(200);
        String newcomer = uniqueLogin("history-new");
        UUID newcomerId = fixtures.user(newcomer, "ANNOTATOR");
        var changed = changeTaskMembers(login(flow.world().creatorLogin()), task,
                Map.of("annotatorIds", List.of(flow.world().annotatorAId(), newcomerId)));
        assertThat(changed.getStatusCode().is2xxSuccessful()).isTrue();

        var reader = login(newcomer);
        assertThat(api().get(reader, task + "/snapshots", List.class).getBody()).isEmpty();
        assertThat((List<?>) api().get(reader, task + "/exports", Map.class).getBody().get("items")).isEmpty();
        for (String path : List.of("/snapshots/", "/results/")) {
            assertThat(api().get(reader, task + path + first.finalSnapshotId(), Map.class)
                    .getStatusCode().value()).isEqualTo(404);
        }
        String file = "/api/v1/files/" + exported.getBody().get("fileId") + "/download";
        assertThat(api().get(reader, file, String.class).getStatusCode().value()).isEqualTo(404);
        assertThat(api().get(actor, file, String.class).getStatusCode().value()).isEqualTo(200);
        var old = api().get(actor, task + "/results/" + first.finalSnapshotId(), Map.class).getBody();
        assertThat(com.nju.lawarg.common.Json.mapper().valueToTree(old).at("/result/validity/basisId").asText())
                .isEqualTo(next.getBody().get("unifiedId"));
        var mine = api().get(login(flow.world().annotatorALogin()), task + "/snapshots", List.class).getBody();
        assertThat(mine.toString()).contains(flow.snapshotA()).doesNotContain(first.finalSnapshotId(), flow.snapshotB());
    }

    @Test
    void legacyFinalShowsOnlyStoredMappingsAndDoesNotReconstructMissingReviews() {
        Finalized current = finalizeFlow("legacy-archive");
        UUID historical = UUID.randomUUID();
        jdbc.update("""
                insert into annotation_snapshot (id, task_id, source_kind, seg_version_id, guide_version_id, content_hash)
                select ?, task_id, 'FINAL', seg_version_id, guide_version_id, content_hash from annotation_snapshot where id = ?
                """, historical, UUID.fromString(current.finalSnapshotId()));
        jdbc.update("""
                with legacy_decisions as (
                    insert into adjudication_decision(id, task_id, seg_version_id, target_kind, target_key,
                        source_snapshot_id, source_item_id, action, decided_value, reason, decided_by)
                    select gen_random_uuid(), d.task_id, d.seg_version_id, d.target_kind, d.target_key,
                        d.source_snapshot_id, d.source_item_id, d.action, d.decided_value, d.reason, d.decided_by
                    from final_snapshot_decision f join adjudication_decision d on d.id = f.decision_id
                    where f.final_snapshot_id = ?
                    returning id
                )
                insert into final_snapshot_decision (final_snapshot_id, decision_id)
                select ?, id from legacy_decisions
                """, UUID.fromString(current.finalSnapshotId()), historical);
        var reply = api().get(current.adjudicator(), "/api/v1/tasks/" + current.flow().taskId()
                + "/results/" + historical, Map.class);
        assertThat(reply.getStatusCode().is2xxSuccessful()).isTrue();
        var result = com.nju.lawarg.common.Json.mapper().valueToTree(reply.getBody());
        assertThat(result.path("valid").asBoolean()).isFalse();
        var evidence = result.at("/result/provenance");
        assertThat(evidence.has("comparisonRound")).isFalse();
        assertThat(evidence.path("historyCaptured").asBoolean()).isFalse();
        assertThat(evidence.path("reviews").isNull()).isTrue();
        assertThat(evidence.path("decisions").size()).isEqualTo(4);
        assertThat(evidence.path("finalizedBy").isNull()).isTrue();
        assertThat(result.at("/result/validity/replacementSnapshotId").isNull()).isTrue();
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
        decide(finalized.adjudicator(), finalized.flow().taskId(),
                Map.of("targetKind", "ELEMENT", "targetKey", finalized.flow().segmentIds().get(0),
                        "action", "RELABEL", "newValue", Map.of("labelCode", "GF"),
                        "reason", "重新标注", "expectedRevision",
                        revision(adjudicationDraft(finalized.adjudicator(), finalized.flow().taskId()))));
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
        // 无关系仍可导出。冻结来源含有的关系须先留下不采纳理由。
        for (String segmentId : flow.segmentIds()) {
            adoptElement(adjudicator, flow.taskId(), flow.snapshotA(), segmentId, "采纳要素");
        }
        var relationTarget = (Map<?, ?>) ((List<?>) adjudicationDraft(adjudicator, flow.taskId())
                .get("relationTargets")).getFirst();
        var exclusion = decide(adjudicator, flow.taskId(), Map.of("targetKind", "RELATION",
                "targetKey", relationTarget.get("targetKey"), "sourceSnapshotId", flow.snapshotA(),
                "sourceItemId", flow.relationNodeA(), "action", "EXCLUDE", "reason", "本案不采用该支持关系"));
        assertThat(exclusion.getStatusCode().value()).as(String.valueOf(exclusion.getBody())).isEqualTo(200);
        reviewGraph(adjudicator, flow.taskId(), flow.segVersionId(),
                "复核", revision(adjudicationDraft(adjudicator, flow.taskId())));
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
