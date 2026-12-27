package com.nju.lawarg;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.common.Json;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentMetadataIT extends SupportFlows {
    // 两个相同的 20 码点片段位于不同位置，正文和理由内均含 UTF-16 代理对。
    private static final String REPEATED = "𠀀🙂" + "甲".repeat(18);
    private static final String TEXT = "序🙂" + REPEATED.repeat(2) + "乙".repeat(20) + "尾注";

    static Stream<Arguments> documentMetadata() {
        return Stream.of(
                Arguments.of("ORDINARY", Map.of(
                        "caseNo", "（2026）虚构民初1号", "courtName", "虚构测试法院", "courtLevel", "基层",
                        "trialLevel", "一审", "judgmentDate", "2026-12-01", "caseNature", "民事",
                        "causeOfAction", "合同纠纷", "resultType", "部分支持"), false),
                Arguments.of("GUIDING", Map.of(
                        "caseName", "虚构指导案例", "publicationDate", "2026-12-02", "caseType", "行政",
                        "relatedArticles", "合成测试法条甲", "keyPoints", "合成裁判要点"), false),
                Arguments.of("REFERENCE", Map.of(
                        "caseName", "虚构参考案例", "repositoryNo", "TEST-REFERENCE-01", "caseType", "刑事",
                        "relatedArticles", "合成测试法条乙", "holdingSummary", "合成裁判要旨"), true));
    }

    @ParameterizedTest(name = "{0} fields persist through import, detail and export")
    @MethodSource("documentMetadata")
    void metadataIsSavedAndReadFromTheActualDocumentInDownloadedJson(
            String documentType, Map<String, String> metadata, boolean uploadFile) {
        String prefix = "metadata-" + documentType.toLowerCase(java.util.Locale.ROOT);
        World users = worldWithText(prefix, TEXT);
        var creator = login(users.creatorLogin());
        String sourceUri = "https://example.test/" + prefix;
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("documentType", documentType);
        form.add("title", "虚构验收文书");
        form.add("metadata", Json.write(metadata));
        form.add("sourceUri", sourceUri);
        if (uploadFile) {
            form.add("file", new ByteArrayResource(TEXT.getBytes(StandardCharsets.UTF_8)) {
                @Override
                public String getFilename() {
                    return "synthetic-reference.txt";
                }
            });
        } else {
            form.add("text", TEXT);
        }

        var headers = api().headers(creator, true);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        var imported = rest.postForEntity("/api/v1/documents/import", new HttpEntity<>(form, headers), Map.class);
        assertThat(imported.getStatusCode().value()).as(String.valueOf(imported.getBody())).isEqualTo(201);
        String documentId = imported.getBody().get("documentId").toString();
        String documentPath = "/api/v1/documents/" + documentId;

        var response = api().get(creator, documentPath, Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        JsonNode detail = Json.mapper().valueToTree(response.getBody());
        assertThat(detail.at("/document/documentType").asText()).isEqualTo(documentType);
        assertThat(detail.at("/document/sourceUri").asText()).isEqualTo(sourceUri);
        assertMetadata(detail.path("metadata"), metadata);
        assertThat(detail.at("/revision/frozenText").asText()).isEqualTo(TEXT);

        var scope = api().post(creator, documentPath + "/scopes",
                Map.of("revisionId", imported.getBody().get("revisionId"), "startCp", 2, "endCp", 62), Map.class);
        assertThat(scope.getStatusCode().value()).as(String.valueOf(scope.getBody())).isEqualTo(201);
        World world = withScope(users, UUID.fromString(scope.getBody().get("id").toString()));
        var flow = prepareFlow(prefix, world, "SF", "SF");
        var adjudicator = login(world.adjudicatorLogin());
        for (String segmentId : flow.segmentIds()) {
            adoptElement(adjudicator, flow.taskId(), flow.snapshotA(), segmentId, "采纳测试要素");
        }
        var relation = decide(adjudicator, flow.taskId(), Map.of(
                "targetKind", "RELATION", "sourceSnapshotId", flow.snapshotA(), "sourceItemId", flow.relationNodeA(),
                "action", "ADOPT", "reason", "采纳测试支持关系"));
        assertThat(relation.getStatusCode().value()).as(String.valueOf(relation.getBody())).isEqualTo(200);

        String taskPath = "/api/v1/tasks/" + flow.taskId();
        var graph = api().postWrite(adjudicator, taskPath + "/graph-confirmation",
                Map.of("reason", "核对测试论证结构", "expectedSegVersionId", flow.segVersionId()),
                revision(adjudicationDraft(adjudicator, flow.taskId())), Map.class);
        assertThat(graph.getStatusCode().value()).as(String.valueOf(graph.getBody())).isEqualTo(200);
        var finalized = finalizeTask(adjudicator, flow.taskId(), revision(graph.getBody()), true);
        assertThat(finalized.getStatusCode().value()).as(String.valueOf(finalized.getBody())).isEqualTo(200);
        var exported = api().post(adjudicator, taskPath + "/exports",
                Map.of("snapshotId", finalized.getBody().get("finalSnapshotId"), "format", "JSON"), Map.class);
        assertThat(exported.getStatusCode().value()).as(String.valueOf(exported.getBody())).isEqualTo(201);

        var download = api().get(adjudicator, "/api/v1/files/" + exported.getBody().get("fileId") + "/download", byte[].class);
        assertThat(download.getStatusCode().value()).isEqualTo(200);
        var artifact = Json.readTree(new String(download.getBody(), StandardCharsets.UTF_8));
        assertThat(artifact.at("/document/documentId").asText()).isEqualTo(documentId);
        assertThat(artifact.at("/document/documentType").asText()).isEqualTo(documentType);
        assertThat(artifact.at("/document/sourceUri").asText()).isEqualTo(sourceUri);
        assertMetadata(artifact.at("/document/caseMetadata"), metadata);
        assertThat(artifact.path("offsetUnit").asText()).isEqualTo("UNICODE_CODE_POINT");
        assertThat(artifact.at("/documentRevision/textLengthCp").asInt()).isEqualTo(64);
        assertThat(artifact.at("/reasonScope/startCp").asInt()).isEqualTo(2);
        assertThat(artifact.at("/reasonScope/endCp").asInt()).isEqualTo(62);
        var segments = artifact.at("/segmentation/segments");
        assertThat(segments.size()).isEqualTo(3);
        for (int i = 0; i < 3; i++) {
            var segment = segments.get(i);
            assertThat(segment.path("segmentId").asText()).isEqualTo(flow.segmentIds().get(i));
            assertThat(segment.path("startCp").asInt()).isEqualTo(2 + 20 * i);
            assertThat(segment.path("endCp").asInt()).isEqualTo(22 + 20 * i);
            assertThat(segment.path("quote").asText()).isEqualTo(i < 2 ? REPEATED : "乙".repeat(20));
        }
        assertThat(artifact.at("/relationNodes/0/kind").asText()).isEqualTo("S");
        assertThat(artifact.at("/relationNodes/0/args/0/segmentId").asText()).isEqualTo(flow.segmentIds().get(0));
        assertThat(artifact.at("/relationNodes/0/args/1/segmentId").asText()).isEqualTo(flow.segmentIds().get(1));
        assertThat(artifact.at("/expressions/0").asText()).isEqualTo("S(P1, P2)");
    }

    private static void assertMetadata(JsonNode actual, Map<String, String> expected) {
        expected.forEach((key, value) -> assertThat(actual.path(key).asText()).as(key).isEqualTo(value));
        actual.fields().forEachRemaining(field -> {
            if (!expected.containsKey(field.getKey())) {
                assertThat(field.getValue().isNull()).as(field.getKey()).isTrue();
            }
        });
    }
}
