package com.nju.lawarg;

import com.nju.lawarg.support.AbstractFlowIT;
import com.nju.lawarg.support.TestApi;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TaskCreationIT extends AbstractFlowIT {

    @Test
    void wrongComparisonMethodReturnsAllowedMethodInsteadOfServerError() {
        var world = world("method");
        var response = api().get(login(world.adjudicatorLogin()), "/api/v1/tasks/" + UUID.randomUUID()
                + "/comparisons", Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(405);
        assertThat(response.getHeaders().getAllow()).contains(org.springframework.http.HttpMethod.POST);
        assertThat(response.getBody().get("code")).isEqualTo("METHOD_NOT_ALLOWED");
    }

    @Test
    void searchAndPendingCountsRespectVisibilityBeforePagination() {
        World world = world("search");
        var first = createFormalTask(world, "Archive_A");
        createFormalTask(world, "ArchiveBA");
        var creator = login(world.creatorLogin());
        String tasks = "/api/v1/tasks?pageSize=1&keyword=";
        var result = api().get(creator, tasks + "archive_a&kind=FORMAL&stage=SEGMENTATION", Map.class).getBody();
        assertThat(result.get("total")).isEqualTo(1);
        assertThat(((Map) ((List) result.get("items")).getFirst()).get("id")).isEqualTo(first.get("id"));
        assertThat(api().get(creator, tasks + "案例&page=2", Map.class).getBody().get("total")).isEqualTo(2);
        assertThat(api().get(creator, tasks + "archive&pending=true", Map.class).getBody().get("total")).isEqualTo(0);
        assertThat(api().get(login(world.annotatorALogin()), tasks + "archive&pending=true", Map.class)
                .getBody().get("total")).isEqualTo(2);
        assertThat(api().get(login(world("outside").creatorLogin()), tasks + "archive", Map.class)
                .getBody().get("total")).isEqualTo(0);
    }

    @Test
    void formalTaskRequiresTwoDistinctAnnotators() {
        World world = world("one-ann");
        TestApi.Session creator = login(world.creatorLogin());
        ResponseEntity<Map> response = api().post(creator, "/api/v1/tasks", Map.of(
                "name", "单人任务",
                "scopeId", world.scopeId().toString(),
                "guideVersionId", world.guideId().toString(),
                "kind", "FORMAL",
                "annotatorIds", List.of(world.annotatorAId().toString()),
                "adjudicatorId", world.adjudicatorId().toString()), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody().get("code")).isEqualTo("INSUFFICIENT_ANNOTATORS");
    }

    @Test
    void adjudicatorCannotAlsoBeComparedAnnotatorInFormalTask() {
        World world = world("conflict");
        TestApi.Session creator = login(world.creatorLogin());
        ResponseEntity<Map> response = api().post(creator, "/api/v1/tasks", Map.of(
                "name", "角色冲突",
                "scopeId", world.scopeId().toString(),
                "guideVersionId", world.guideId().toString(),
                "kind", "FORMAL",
                "annotatorIds", List.of(world.annotatorAId().toString(), world.adjudicatorId().toString()),
                "adjudicatorId", world.adjudicatorId().toString()), Map.class);
        // 裁定者未获标注员角色，先被角色校验阻断；无论哪条规则生效，都必须拒绝
        assertThat(response.getStatusCode().value()).isEqualTo(422);
    }

    @Test
    void publicAnswerCaseCannotBecomeFormalBlindTask() {
        String creator = uniqueLogin("pub-creator");
        UUID creatorId = fixtures.user(creator, "CREATOR");
        UUID guideId = fixtures.guide(creatorId);
        var document = fixtures.document(creatorId, "公开答案案例正文", true);
        TestApi.Session session = login(creator);
        String a = uniqueLogin("pub-a");
        String b = uniqueLogin("pub-b");
        String adj = uniqueLogin("pub-adj");
        UUID aId = fixtures.user(a, "ANNOTATOR");
        UUID bId = fixtures.user(b, "ANNOTATOR");
        UUID adjId = fixtures.user(adj, "ADJUDICATOR");
        ResponseEntity<Map> response = api().post(session, "/api/v1/tasks", Map.of(
                "name", "公开答案正式任务",
                "scopeId", document.scopeId().toString(),
                "guideVersionId", guideId.toString(),
                "kind", "FORMAL",
                "annotatorIds", List.of(aId.toString(), bId.toString()),
                "adjudicatorId", adjId.toString()), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody().get("code")).isEqualTo("ANSWER_PUBLIC_FORMAL");
    }

    @Test
    void createdTaskExposesMembersAndStageState() {
        World world = world("create");
        Map<String, Object> task = createFormalTask(world, "正式任务");
        UUID taskId = UUID.fromString(task.get("id").toString());
        assertThat(task.get("kind")).isEqualTo("FORMAL");
        assertThat((Integer) task.get("annotatorCount")).isEqualTo(2);
        assertThat(task.get("unifiedConfirmed")).isEqualTo(false);
        assertThat((Boolean) task.get("canAnnotate")).isEqualTo(false);

        TestApi.Session annotator = login(world.annotatorALogin());
        Map<?, ?> view = api().get(annotator, "/api/v1/tasks/" + taskId, Map.class).getBody();
        assertThat(view.get("myRole")).isEqualTo("ANNOTATOR");
        assertThat((Boolean) view.get("canAnnotate")).isEqualTo(true);
    }

    @Test
    void importingTxtFileFreezesRevisionAndDetectsScopeCandidate() {
        String creator = uniqueLogin("import");
        fixtures.user(creator, "CREATOR");
        TestApi.Session session = login(creator);
        String text = "𠮷某曾援引原审判决如下。某判决书正文。本院认为，依法成立的合同对当事人具有约束力。"
                + "本案中，被告未按约履行义务，应承担违约责任。判决如下：一、被告支付款项。";

        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("documentType", "ORDINARY");
        form.add("title", "导入测试文书");
        form.add("sourceUri", "https://example.org/synthetic-case");
        form.add("answerPublic", "false");
        form.add("text", text);
        HttpHeaders headers = api().headers(session, true);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        ResponseEntity<Map> response = rest.postForEntity("/api/v1/documents/import",
                new HttpEntity<>(form, headers), Map.class);

        assertThat(response.getStatusCode().value()).isEqualTo(201);
        Map<?, ?> body = response.getBody();
        assertThat(body.get("revisionNo")).isEqualTo(1);
        assertThat((Integer) body.get("candidateStartCp")).isGreaterThan(0);
        assertThat((Integer) body.get("candidateEndCp")).isGreaterThan((Integer) body.get("candidateStartCp"));

        assertThat(com.nju.lawarg.common.CodePoints.substring(text,
                (Integer) body.get("candidateStartCp"), (Integer) body.get("candidateEndCp")))
                .isEqualTo("依法成立的合同对当事人具有约束力。本案中，被告未按约履行义务，应承担违约责任。");
        var detail = api().get(session, "/api/v1/documents/" + body.get("documentId"), Map.class);
        assertThat(((Map<?, ?>) detail.getBody().get("document")).get("sourceUri"))
                .isEqualTo("https://example.org/synthetic-case");

        // 确认范围后可以创建任务
        ResponseEntity<Map> scope = api().post(session, "/api/v1/documents/" + body.get("documentId") + "/scopes",
                Map.of("revisionId", body.get("revisionId"),
                        "startCp", body.get("candidateStartCp"),
                        "endCp", body.get("candidateEndCp")), Map.class);
        assertThat(scope.getStatusCode().value()).isEqualTo(201);
    }

    @Test
    void importingDocxBytesExtractsText() throws Exception {
        String creator = uniqueLogin("docx");
        fixtures.user(creator, "CREATOR");
        TestApi.Session session = login(creator);
        byte[] docx;
        try (var out = new java.io.ByteArrayOutputStream();
             var document = new org.apache.poi.xwpf.usermodel.XWPFDocument()) {
            document.createParagraph().createRun().setText("本院认为，原告的诉讼请求部分成立。");
            document.createParagraph().createRun().setText("判决如下：被告支付原告款项。");
            document.write(out);
            docx = out.toByteArray();
        }

        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("documentType", "ORDINARY");
        form.add("title", "DOCX 导入");
        form.add("answerPublic", "false");
        form.add("file", new ByteArrayResource(docx) {
            @Override
            public String getFilename() {
                return "case.docx";
            }
        });
        HttpHeaders headers = api().headers(session, true);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        ResponseEntity<Map> response = rest.postForEntity("/api/v1/documents/import",
                new HttpEntity<>(form, headers), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        assertThat(String.valueOf(response.getBody().get("frozenText"))).contains("本院认为");
    }

    @Test
    void unsupportedFileTypeIsRejected() {
        String creator = uniqueLogin("badfile");
        fixtures.user(creator, "CREATOR");
        TestApi.Session session = login(creator);
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("documentType", "ORDINARY");
        form.add("title", "非法格式");
        form.add("answerPublic", "false");
        form.add("file", new ByteArrayResource("binary".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return "case.exe";
            }
        });
        HttpHeaders headers = api().headers(session, true);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        ResponseEntity<Map> response = rest.postForEntity("/api/v1/documents/import",
                new HttpEntity<>(form, headers), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(415);
    }

    @Test
    void demoCannotLoseItsLastPreparerButCanReplaceThemAtomically() {
        World world = world("demo-member");
        var creator = login(world.creatorLogin());
        var created = api().post(creator, "/api/v1/tasks", Map.of(
                "name", "示范人员调整", "kind", "DEMO", "scopeId", world.scopeId(),
                "guideVersionId", world.guideId(), "annotatorIds", List.of(world.annotatorAId()),
                "adjudicatorId", world.adjudicatorId()), Map.class);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        var id = UUID.fromString(created.getBody().get("id").toString());
        String path = "/api/v1/tasks/" + id;
        String revision = api().get(creator, path, Map.class).getHeaders().getETag();
        String active = "select user_id from task_member where task_id=? and member_kind='ANNOTATOR' and ended_at is null";
        var rejected = updateMembers(creator, path, revision, UUID.randomUUID(), Map.of("annotatorIds", List.of()));
        assertThat(jdbc.queryForList(active, UUID.class, id)).containsExactly(world.annotatorAId());
        assertThat(rejected.getStatusCode().value()).isEqualTo(422);
        assertThat(rejected.getBody().get("code")).isEqualTo("INSUFFICIENT_ANNOTATORS");
        assertThat(api().get(creator, path, Map.class).getHeaders().getETag()).isEqualTo(revision);
        assertThat(updateMembers(creator, path, revision, UUID.randomUUID(),
                Map.of("annotatorIds", List.of(world.annotatorBId()))).getStatusCode().value()).isEqualTo(200);
        assertThat(jdbc.queryForList(active, UUID.class, id)).containsExactly(world.annotatorBId());
    }

    @Test
    void concurrentConflictingAssignmentsCompareAndSwapAndPreserveEndedRoles() throws Exception {
        World world = world("roles-racing");
        UUID taskId = UUID.fromString(createFormalTask(world, "并发角色指派").get("id").toString());
        var session = login(world.creatorLogin());
        UUID dual = fixtures.user(uniqueLogin("dual-qualified"), "ANNOTATOR", "ADJUDICATOR");
        String path = "/api/v1/tasks/" + taskId;
        String revision = api().get(session, path, Map.class).getHeaders().getETag();
        var original = List.of(world.annotatorAId(), world.annotatorBId());
        var first = Map.of("annotatorIds", List.of(world.annotatorAId(), world.annotatorBId(), dual));
        var second = Map.of("annotatorIds", original, "adjudicatorId", dual);
        UUID firstKey = UUID.randomUUID();
        UUID secondKey = UUID.randomUUID();
        var start = new java.util.concurrent.CyclicBarrier(2);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                start.await(10, java.util.concurrent.TimeUnit.SECONDS);
                return updateMembers(session, path, revision, firstKey, first);
            });
            var b = pool.submit(() -> {
                start.await(10, java.util.concurrent.TimeUnit.SECONDS);
                return updateMembers(session, path, revision, secondKey, second);
            });
            var aResult = a.get(20, java.util.concurrent.TimeUnit.SECONDS);
            var bResult = b.get(20, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(List.of(aResult.getStatusCode().value(), bResult.getStatusCode().value()))
                    .containsExactlyInAnyOrder(200, 412);
            boolean firstWon = aResult.getStatusCode().value() == 200;
            assertThat(updateMembers(session, path, revision, firstWon ? firstKey : secondKey, firstWon ? first : second)
                    .getStatusCode().value()).isEqualTo(200);
            assertThat(updateMembers(session, path, revision, firstWon ? firstKey : secondKey, firstWon ? second : first)
                    .getStatusCode().value()).isEqualTo(409);
            assertThat(jdbc.queryForList("select member_kind from task_member where task_id=? and user_id=? and ended_at is null",
                    String.class, taskId, dual)).containsExactly(firstWon ? "ANNOTATOR" : "ADJUDICATOR");
            String next = api().get(session, path, Map.class).getHeaders().getETag();
            var replacement = firstWon ? second : Map.of("annotatorIds", first.get("annotatorIds"), "adjudicatorId", world.adjudicatorId());
            assertThat(updateMembers(session, path, next, UUID.randomUUID(), replacement).getStatusCode().value()).isEqualTo(200);
            assertThat(jdbc.queryForList("select member_kind from task_member where task_id=? and user_id=? and ended_at is not null",
                    String.class, taskId, dual)).containsExactly(firstWon ? "ANNOTATOR" : "ADJUDICATOR");
            assertThat(jdbc.queryForList("select member_kind from task_member where task_id=? and user_id=? and ended_at is null",
                    String.class, taskId, dual)).containsExactly(firstWon ? "ADJUDICATOR" : "ANNOTATOR");
        }
    }

    private ResponseEntity<Map> updateMembers(TestApi.Session session, String path, String revision, UUID key, Object body) {
        HttpHeaders headers = api().headers(session, true);
        headers.set(HttpHeaders.IF_MATCH, revision);
        headers.set("Idempotency-Key", key.toString());
        return rest.exchange(path + "/members", org.springframework.http.HttpMethod.PATCH,
                new HttpEntity<>(body, headers), Map.class);
    }
}
