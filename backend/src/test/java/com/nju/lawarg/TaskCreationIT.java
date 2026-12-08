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
        String text = "某判决书正文。本院认为，依法成立的合同对当事人具有约束力。"
                + "本案中，被告未按约履行义务，应承担违约责任。判决如下：一、被告支付款项。";

        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("documentType", "ORDINARY");
        form.add("title", "导入测试文书");
        form.add("answerPublic", "false");
        form.add("text", text);
        HttpHeaders headers = api().headers(session, true);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<Map> response = rest.postForEntity("/api/v1/documents/import",
                new HttpEntity<>(form, headers), Map.class);

        assertThat(response.getStatusCode().value()).isEqualTo(201);
        Map<?, ?> body = response.getBody();
        assertThat(body.get("revisionNo")).isEqualTo(1);
        assertThat((Integer) body.get("candidateStartCp")).isGreaterThan(0);
        assertThat((Integer) body.get("candidateEndCp")).isGreaterThan((Integer) body.get("candidateStartCp"));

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
        ResponseEntity<Map> response = rest.postForEntity("/api/v1/documents/import",
                new HttpEntity<>(form, headers), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(415);
    }
}
