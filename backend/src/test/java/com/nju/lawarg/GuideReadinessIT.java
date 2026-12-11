package com.nju.lawarg;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nju.lawarg.support.AbstractFlowIT;
import com.nju.lawarg.support.TestApi.Session;
import com.nju.lawarg.common.Hashes;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GuideReadinessIT extends AbstractFlowIT {
    private Map<String, Object> completeGuide() throws Exception {
        try (var input = getClass().getResourceAsStream("/seed/guide-v1.2.json")) {
            Map<String, Object> body = new ObjectMapper().readValue(input, new TypeReference<>() { });
            body.put("versionCode", uniqueLogin("guide"));
            body.put("confirmed", true);
            body.put("previewHash", Hashes.sha256(SOURCE));
            body.put("relationRules", List.of(
                    Map.of("code", "S", "ordered", true, "minimumArguments", 2, "maximumArguments", 2, "definition", "支持"),
                    Map.of("code", "A", "ordered", true, "minimumArguments", 2, "maximumArguments", 2, "definition", "反对"),
                    Map.of("code", "M", "ordered", true, "minimumArguments", 2, "maximumArguments", 2, "definition", "匹配"),
                    Map.of("code", "J", "ordered", false, "minimumArguments", 2, "definition", "组合"),
                    Map.of("code", "I", "ordered", false, "minimumArguments", 2, "definition", "同一")));
            return body;
        }
    }

    private static final byte[] SOURCE = "合成指南 v2.1\n管理员应核对源文件和结构化内容。"
            .getBytes(StandardCharsets.UTF_8);

    private ResponseEntity<Map> register(Session admin, Map<String, Object> data) {
        return upload(admin, "/api/v1/guides", "course-guide-v2.1.txt", SOURCE, data, UUID.randomUUID());
    }

    private ResponseEntity<Map> upload(Session session, String path, String filename, byte[] bytes,
                                       Map<String, Object> data, UUID key) {
        var parts = new LinkedMultiValueMap<String, Object>();
        parts.add("file", new ByteArrayResource(bytes) {
            @Override public String getFilename() { return filename; }
        });
        if (data != null) {
            var json = new HttpHeaders();
            json.setContentType(MediaType.APPLICATION_JSON);
            parts.add("data", new HttpEntity<>(data, json));
        }
        var headers = api().headers(session, true);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        if (key != null) headers.set("Idempotency-Key", key.toString());
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(parts, headers), Map.class);
    }

    private ResponseEntity<Map> activate(Session admin, String id) {
        return activate(admin, id, 0L, UUID.randomUUID());
    }

    private ResponseEntity<Map> activate(Session admin, String id, Long revision, UUID key) {
        var headers = api().headers(admin, true);
        if (revision != null) headers.setIfMatch("\"" + revision + "\"");
        if (key != null) headers.set("Idempotency-Key", key.toString());
        return rest.exchange("/api/v1/guides/" + id + "/activate", HttpMethod.POST,
                new HttpEntity<>(Map.of(), headers), Map.class);
    }

    private Session admin() {
        String login = uniqueLogin("guide-admin");
        fixtures.user(login, "ADMIN");
        return login(login);
    }

    @Test
    void docxAndTextPdfGuidesAreParsedAndInvalidRulesNeverReplaceTheActiveGuide() throws Exception {
        var admin = admin();
        var original = fixtures.guide(UUID.fromString(admin.userId()));
        byte[] docx;
        try (var document = new XWPFDocument(); var out = new ByteArrayOutputStream()) {
            document.createParagraph().createRun().setText("合成 DOCX 指南 v2.3");
            document.write(out);
            docx = out.toByteArray();
        }
        byte[] pdf;
        try (var document = new PDDocument(); var out = new ByteArrayOutputStream()) {
            var page = new PDPage();
            document.addPage(page);
            try (var content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(54, 720);
                content.showText("Synthetic guide source document v2.4");
                content.endText();
            }
            document.save(out);
            pdf = out.toByteArray();
        }
        String preview = "/api/v1/guides/import-preview";
        assertThat(upload(admin, preview, "guide.docx", docx, null, null).getBody())
                .containsEntry("text", "合成 DOCX 指南 v2.3").containsEntry("suggestedVersion", "v2.3");
        assertThat(upload(admin, preview, "guide.pdf", pdf, null, null).getBody())
                .containsEntry("text", "Synthetic guide source document v2.4").containsEntry("suggestedVersion", "v2.4");
        var observer = login(world("source-visibility").creatorLogin());
        assertThat(upload(observer, preview, "guide.pdf", pdf, null, null).getStatusCode().value()).isEqualTo(403);
        var data = completeGuide();
        var rules = (List<?>) data.get("relationRules");
        data.put("relationRules", rules.subList(1, rules.size()));
        assertThat(register(admin, data).getStatusCode().value()).isEqualTo(422);
        assertThat(api().get(admin, "/api/v1/guides/active", Map.class).getBody())
                .containsEntry("versionId", original.toString());
    }

    @Test
    void sourcePreviewAndRegistrationVerifyActualBytesAndReplayWithoutLosingHistory() throws Exception {
        Session admin = admin();
        String name = "course-guide-v2.1.txt";
        String root = "/api/v1/guides";
        var preview = upload(admin, root + "/import-preview", name, SOURCE, null, null);
        assertThat(preview.getStatusCode().value()).isEqualTo(200);
        assertThat(preview.getBody()).containsEntry("originalName", name).containsEntry("suggestedVersion", "v2.1")
                .containsEntry("sourceHash", Hashes.sha256(SOURCE));
        var badFormat = upload(admin, root + "/import-preview", "unsupported.doc", SOURCE, null, null);
        assertThat(badFormat.getStatusCode().value()).isEqualTo(422);
        var badPdf = upload(admin, root + "/import-preview", "unreadable.pdf", SOURCE, null, null);
        assertThat(badPdf.getStatusCode().value()).isEqualTo(422);
        var data = completeGuide();
        var bytesChanged = "changed bytes under the same name".getBytes(StandardCharsets.UTF_8);
        assertThat(upload(admin, root, name, bytesChanged, data, UUID.randomUUID()).getStatusCode().value()).isEqualTo(422);
        UUID key = UUID.randomUUID();
        var created = upload(admin, root, name, SOURCE, data, key);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        assertThat(created.getHeaders().getETag()).isEqualTo("\"0\"");
        assertThat(upload(admin, root, name, bytesChanged, data, key).getStatusCode().value()).isEqualTo(409);
        String id = created.getBody().get("id").toString();
        UUID activationKey = UUID.randomUUID();
        assertThat(activate(admin, id, null, activationKey).getStatusCode().value()).isEqualTo(428);
        assertThat(activate(admin, id, 10L, activationKey).getStatusCode().value()).isEqualTo(412);
        var active = activate(admin, id, 0L, activationKey);
        assertThat(active.getStatusCode().value()).isEqualTo(200);
        assertThat(active.getHeaders().getETag()).isEqualTo("\"1\"");
        assertThat(activate(admin, id, 0L, activationKey).getBody()).isEqualTo(active.getBody());
        assertThat(upload(admin, root, name, SOURCE, data, key).getBody()).isEqualTo(created.getBody());
        assertThat(api().get(admin, root + "/" + id + "/source", byte[].class).getBody()).isEqualTo(SOURCE);
        assertThat(api().get(admin, root + "?state=ACTIVE&pageSize=1", Map.class).getBody())
                .containsEntry("activeVersionId", id).containsEntry("total", 1);
        var persisted = jdbc.queryForMap("""
                select g.source_hash, f.original_name from guide_version g join file_object f on f.id=g.source_file_id
                where g.id=?
                """, UUID.fromString(id));
        assertThat(persisted).containsEntry("source_hash", Hashes.sha256(SOURCE)).containsEntry("original_name", name);
    }

    @Test
    void guideDraftsAreVisibleOnlyToAdministratorsUntilActivated() throws Exception {
        var admin = admin();
        World world = world("guide-visible");
        var reader = login(world.annotatorALogin());
        var created = register(admin, completeGuide());
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        String draftId = created.getBody().get("id").toString();

        var ordinaryList = api().get(reader, "/api/v1/guides", Map.class);
        var ordinaryDetail = api().get(reader, "/api/v1/guides/" + draftId, Map.class);
        org.assertj.core.api.SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(ordinaryList.getStatusCode().value()).isEqualTo(200);
            softly.assertThat(ordinaryList.getBody().toString())
                    .contains(world.guideId().toString()).doesNotContain(draftId);
            softly.assertThat(ordinaryDetail.getStatusCode().value()).isEqualTo(404);
            softly.assertThat(ordinaryDetail.getBody()).doesNotContainKeys("sections", "labels");
        });
        assertThat(api().get(admin, "/api/v1/guides", Map.class).getBody().toString()).contains(draftId);
        assertThat(api().get(admin, "/api/v1/guides/" + draftId, Map.class).getBody()).containsKeys("sections", "labels");
        assertThat(activate(admin, draftId)
                .getStatusCode().value()).isEqualTo(200);
        assertThat(api().get(reader, "/api/v1/guides/" + draftId, Map.class).getBody()).containsKeys("sections", "labels");
        assertThat(api().get(reader, "/api/v1/guides/" + world.guideId(), Map.class).getBody()).containsKeys("sections", "labels");
    }

    @Test
    void databaseRejectsASecondActiveGuide() throws Exception {
        var admin = admin();
        UUID original = fixtures.guide(UUID.fromString(admin.userId()));
        var draft = register(admin, completeGuide());
        UUID draftId = UUID.fromString(draft.getBody().get("id").toString());
        assertThatThrownBy(() -> jdbc.update("update guide_version set state='ACTIVE' where id=?", draftId))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
        assertThat(jdbc.queryForObject("select id from guide_version where state='ACTIVE'", UUID.class))
                .isEqualTo(original);
    }

    @Test
    void concurrentActivationsCommitAndLeaveOneActiveVersion() throws Exception {
        var admin = admin();
        var ids = new ArrayList<String>();
        for (int i = 0; i < 3; i++) {
            var draft = register(admin, completeGuide());
            ids.add(draft.getBody().get("id").toString());
        }
        var ready = new CountDownLatch(ids.size());
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(ids.size())) {
            var futures = ids.stream().map(id -> pool.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
                return activate(admin, id);
            })).toList();
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (var future : futures) {
                assertThat(future.get(20, TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(200);
            }
        }
        assertThat(jdbc.queryForList("select id::text from guide_version where state='ACTIVE'", String.class))
                .singleElement().isIn(ids);
        for (var id : ids) {
            assertThat(api().get(admin, "/api/v1/guides/" + id, Map.class).getBody().get("labels"))
                    .asList().hasSize(15);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void incompleteDraftCannotReplacePreviousActiveVersion() throws Exception {
        var admin = admin();
        UUID previous = fixtures.guide(UUID.fromString(admin.userId()));
        var body = completeGuide();
        ((List<Map<String, Object>>) body.get("labels")).removeIf(l -> "GM-O".equals(l.get("code")));
        assertThat(register(admin, body).getStatusCode().value()).isEqualTo(422);
        var draft = register(admin, completeGuide());
        assertThat(draft.getStatusCode().value()).isEqualTo(201);
        String draftId = draft.getBody().get("id").toString();
        jdbc.update("delete from label_definition where guide_version_id=? and code='GM-O'", UUID.fromString(draftId));
        var activate = activate(admin, draftId);
        assertThat(activate.getStatusCode().value()).isEqualTo(422);
        assertThat(activate.getBody().get("code")).isEqualTo("GUIDE_INCOMPLETE");
        assertThat(api().get(admin, "/api/v1/guides/active", Map.class).getBody().get("versionId")).isEqualTo(previous.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"duplicate-label", "unknown-label", "wrong-base", "wrong-proposition", "missing-section", "duplicate-section", "blank-section"})
    @SuppressWarnings("unchecked")
    void malformedDictionaryIsRejectedBeforePersistence(String defect) throws Exception {
        var admin = admin();
        var body = completeGuide();
        var labels = (List<Map<String, Object>>) body.get("labels");
        var sections = (List<Map<String, Object>>) body.get("sections");
        switch (defect) {
            case "duplicate-label" -> labels.add(new LinkedHashMap<>(labels.getFirst()));
            case "unknown-label" -> labels.getFirst().put("code", "GM-C");
            case "wrong-base" -> labels.getFirst().put("baseType", "GM");
            case "wrong-proposition" -> labels.getFirst().put("proposition", true);
            case "missing-section" -> labels.getFirst().put("sectionKey", "absent");
            case "duplicate-section" -> sections.add(new LinkedHashMap<>(sections.getFirst()));
            case "blank-section" -> sections.getFirst().put("body", "  ");
        }
        var response = register(admin, body);
        assertThat(response.getStatusCode().value()).as(defect + ": " + response.getBody()).isEqualTo(422);
        assertThat(jdbc.queryForObject("select count(*) from guide_version where version_code=?", Integer.class, body.get("versionCode"))).isZero();
    }

    @Test
    void newFormalTaskRejectsDraftAndRetiredGuideButHistoryKeepsItsOriginalVersion() throws Exception {
        World w = world("guide-task");
        String historic = createFormalTask(w, "历史任务").get("id").toString();
        var admin = admin();
        var draft = register(admin, completeGuide());
        assertThat(draft.getStatusCode().value()).isEqualTo(201);
        String draftId = draft.getBody().get("id").toString();
        var taskBody = Map.of("name", "禁止草案", "scopeId", w.scopeId(), "guideVersionId", draftId,
                "kind", "FORMAL", "annotatorIds", List.of(w.annotatorAId(), w.annotatorBId()), "adjudicatorId", w.adjudicatorId());
        assertThat(api().post(login(w.creatorLogin()), "/api/v1/tasks", taskBody, Map.class).getStatusCode().value()).isEqualTo(422);
        assertThat(activate(admin, draftId).getStatusCode().value()).isEqualTo(200);
        assertThat(api().post(login(w.creatorLogin()), "/api/v1/tasks", taskBody, Map.class).getStatusCode().value()).isEqualTo(201);
        var oldBody = new LinkedHashMap<String, Object>(taskBody);
        oldBody.put("guideVersionId", w.guideId());
        assertThat(api().post(login(w.creatorLogin()), "/api/v1/tasks", oldBody, Map.class).getStatusCode().value()).isEqualTo(422);
        assertThat(api().get(login(w.creatorLogin()), "/api/v1/tasks/" + historic, Map.class).getBody().get("guideVersionId")).isEqualTo(w.guideId().toString());
    }
}
