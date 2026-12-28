package com.nju.lawarg;

import com.nju.lawarg.support.AbstractFlowIT;
import com.nju.lawarg.support.TestApi;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

class CourseFinalTaskContractIT extends AbstractFlowIT {
    @Test
    void concurrentTaskCreationReplaysTheOriginalViewAndETag() {
        var world = world("create-receipt");
        var creator = login(world.creatorLogin());
        var body = taskBody(world, "并发建任务");
        UUID key = UUID.randomUUID();

        assertThat(post(creator, "/api/v1/tasks", body, null, null).getStatusCode().value()).isEqualTo(428);

        var first = CompletableFuture.supplyAsync(() -> post(creator, "/api/v1/tasks", body, key, null));
        var second = post(creator, "/api/v1/tasks", body, key, null);
        var original = first.join();
        assertThat(original.getStatusCode().value()).isEqualTo(201);
        assertThat(second.getStatusCode()).isEqualTo(original.getStatusCode());
        assertThat(second.getBody()).isEqualTo(original.getBody());
        assertThat(second.getHeaders().getETag()).isEqualTo(original.getHeaders().getETag()).isNotNull();
        assertThat(post(creator, "/api/v1/tasks", taskBody(world, "已更换名称"), key, null)
                .getStatusCode().value()).isEqualTo(409);
        assertThat(jdbc.queryForObject("select count(*) from annotation_task where scope_id = ?", Long.class,
                world.scopeId())).isEqualTo(1L);
    }

    @Test
    void taskPageFiltersBeforeSortingAndPaginationAndHidesUnrelatedTasks() {
        var world = world("task-page");
        var other = world("task-page-other");
        var otherTask = createFormalTask(other, "其他成员的任务");
        var first = createFormalTask(world, "列表较早任务");
        var second = createFormalTask(world, "列表较新任务");
        var reader = login(world.annotatorALogin());
        var firstPage = page(reader, "/api/v1/tasks?kind=FORMAL&stage=SEGMENTATION&page=1&pageSize=1");
        var secondPage = page(reader, "/api/v1/tasks?kind=FORMAL&stage=SEGMENTATION&page=2&pageSize=1");
        assertThat(firstPage.get("total")).isEqualTo(2);
        assertThat(firstPage.get("pageSize")).isEqualTo(1);
        assertThat(((Map<?, ?>) ((List<?>) firstPage.get("items")).getFirst()).get("id")).isEqualTo(second.get("id"));
        assertThat(((Map<?, ?>) ((List<?>) secondPage.get("items")).getFirst()).get("id")).isEqualTo(first.get("id"));
        assertThat(firstPage.toString()).doesNotContain(otherTask.get("id").toString());
        assertThat(page(reader, "/api/v1/tasks?kind=DEMO").get("total")).isEqualTo(0);
        assertThat(page(reader, "/api/v1/tasks?stage=COMPLETED").get("total")).isEqualTo(0);
        assertThat(api().get(reader, "/api/v1/tasks?pageSize=101", Map.class).getStatusCode().value()).isEqualTo(422);
        assertThat(api().get(reader, "/api/v1/tasks?page=invalid", Map.class).getStatusCode().value()).isEqualTo(422);
    }

    @Test
    void documentImportHashesTheActualFileAndScopeChecksRevision() {
        var world = world("doc-receipt");
        var creator = login(world.creatorLogin());
        UUID key = UUID.randomUUID();
        var imported = upload(creator, key, "本院认为，事实明确。").getBody();
        assertThat(imported).containsKeys("documentId", "revisionId");
        assertThat(upload(creator, key, "本院认为，事实明确。").getBody()).isEqualTo(imported);
        assertThat(upload(creator, key, "本院认为，事实不明。").getStatusCode().value()).isEqualTo(409);

        String path = "/api/v1/documents/" + imported.get("documentId") + "/scopes";
        var body = Map.of("revisionId", imported.get("revisionId"), "startCp", 0, "endCp", 4);
        UUID scopeKey = UUID.randomUUID();
        assertThat(post(creator, path, body, scopeKey, null).getStatusCode().value()).isEqualTo(428);
        assertThat(post(creator, path, body, scopeKey, "0").getStatusCode().value()).isEqualTo(412);
        var scope = post(creator, path, body, scopeKey, "1");
        assertThat(scope.getStatusCode().value()).isEqualTo(201);
        assertThat(post(creator, path, body, scopeKey, "1").getBody()).isEqualTo(scope.getBody());
        assertThat(post(login(world.annotatorALogin()), path, body, scopeKey, "1").getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void redactionRecordsNewTextRevisionWhilePreservingTheOriginalAndItsEvidence() {
        var world = world("doc-redaction");
        var creator = login(world.creatorLogin());
        var original = upload(creator, UUID.randomUUID(), "本院认为，甲方住址为示例路。").getBody();
        String path = "/api/v1/documents/" + original.get("documentId") + "/revisions";
        var change = Map.of("text", "本院认为，甲方住址为［已脱敏］。", "redactionScope", "裁判理由内的街道地址",
                "redactionNote", "人工替换为占位符");
        UUID key = UUID.randomUUID();
        var revised = post(creator, path, change, key, "1");
        assertThat(revised.getStatusCode().value()).isEqualTo(201);
        assertThat(revised.getHeaders().getETag()).isEqualTo("\"2\"");
        assertThat(post(creator, path, change, key, "1").getBody()).isEqualTo(revised.getBody());
        assertThat(post(creator, path, change, UUID.randomUUID(), "1").getStatusCode().value()).isEqualTo(412);
        var originalRevision = api().get(creator, path + "/" + original.get("revisionId"), Map.class).getBody();
        assertThat(originalRevision.get("frozenText")).isEqualTo(original.get("frozenText"));
        assertThat(((Map<?, ?>) originalRevision.get("redaction")).get("applied")).isEqualTo(false);
        var newRevision = api().get(creator, path + "/" + revised.getBody().get("revisionId"), Map.class).getBody();
        assertThat(((Map<?, ?>) newRevision.get("redaction")).get("scope")).isEqualTo("裁判理由内的街道地址");
        assertThat(api().get(login(world.annotatorALogin()), path + "/" + original.get("revisionId"),
                Map.class).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void returnedProposalCreatesAnIndependentRevisionAndOldReceiptStillReplays() {
        var world = world("return-proposal");
        UUID task = UUID.fromString(createFormalTask(world, "独立提案修订").get("id").toString());
        var author = login(world.annotatorALogin());
        var adjudicator = login(world.adjudicatorLogin());
        String taskPath = "/api/v1/tasks/" + task;
        assertThat(api().get(author, taskPath, Map.class).getBody()).containsEntry("myProposalState", "NOT_STARTED");
        String base = taskPath + "/segmentation-proposals";
        String own = base + "/me";
        var draft = saveProposal(world.annotatorALogin(), task, defaultSpans(world.reasonText()), 0);
        String version = draft.get("revision").toString();
        UUID submitKey = UUID.randomUUID();
        assertThat(post(author, own + "/submit", Map.of("revision", version, "operationId", submitKey),
                null, null).getStatusCode().value()).isEqualTo(428);
        var submitted = post(author, own + "/submit", Map.of(), submitKey, version);
        assertThat(submitted.getStatusCode().value()).isEqualTo(200);
        var id = submitted.getBody().get("proposalId");
        String submittedRevision = api().get(author, own, Map.class).getBody().get("revision").toString();
        var returned = post(adjudicator, base + "/" + id + "/feedback",
                Map.of("note", "合并误分的相邻片段"), UUID.randomUUID(), submittedRevision);
        assertThat(returned.getStatusCode().value()).isEqualTo(201);
        assertThat(api().get(author, taskPath, Map.class).getBody()).containsEntry("myProposalState", "RETURNED");
        assertThat(api().get(login(world.annotatorBLogin()), taskPath, Map.class).getBody())
                .containsEntry("myProposalState", "NOT_STARTED");
        var released = api().get(author, own, Map.class).getBody();
        assertThat(((Map<?, ?>) released.get("feedback")).get("note")).isEqualTo("合并误分的相邻片段");
        var fresh = post(author, own + "/revisions", Map.of(), UUID.randomUUID(), submittedRevision);
        assertThat(fresh.getStatusCode().value()).isEqualTo(201);
        assertThat(fresh.getBody().get("segVersionId")).isNotEqualTo(id);
        assertThat(fresh.getBody().get("state")).isEqualTo("DRAFT");
        assertThat(api().get(author, taskPath, Map.class).getBody()).containsEntry("myProposalState", "DRAFT");
        assertThat(post(author, own + "/submit", Map.of(), submitKey, version).getBody()).isEqualTo(submitted.getBody());
        assertThat(jdbc.queryForObject("select state from segmentation_version where id = ?",
                String.class, UUID.fromString(id.toString()))).isEqualTo("SUBMITTED");
    }

    private ResponseEntity<Map> upload(TestApi.Session session, UUID key, String text) {
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("documentType", "ORDINARY");
        body.add("file", new org.springframework.core.io.ByteArrayResource(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() { return "synthetic.txt"; }
        });
        var headers = api().headers(session, true);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.set("Idempotency-Key", key.toString());
        return rest.exchange("/api/v1/documents/import", HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    private ResponseEntity<Map> post(TestApi.Session session, String path, Object body, UUID key, String version) {
        HttpHeaders headers = api().headers(session, true);
        if (key != null) headers.set("Idempotency-Key", key.toString());
        if (version != null) headers.setIfMatch("\"" + version + "\"");
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    private Map<?, ?> page(TestApi.Session actor, String path) {
        var result = api().get(actor, path, Map.class);
        assertThat(result.getStatusCode().value()).as(path).isEqualTo(200);
        return result.getBody();
    }

    private Map<String, Object> taskBody(World world, String name) {
        return Map.of("name", name, "scopeId", world.scopeId(), "guideVersionId", world.guideId(),
                "kind", "FORMAL", "annotatorIds", List.of(world.annotatorAId(), world.annotatorBId()),
                "adjudicatorId", world.adjudicatorId());
    }
}
