package com.nju.lawarg;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nju.lawarg.support.AbstractFlowIT;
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
            return body;
        }
    }

    private com.nju.lawarg.support.TestApi.Session admin() {
        String login = uniqueLogin("guide-admin");
        fixtures.user(login, "ADMIN");
        return login(login);
    }

    @Test
    void guideDraftsAreVisibleOnlyToAdministratorsUntilActivated() throws Exception {
        var admin = admin();
        World world = world("guide-visible");
        var reader = login(world.annotatorALogin());
        var created = api().post(admin, "/api/v1/admin/guides", completeGuide(), Map.class);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        String draftId = created.getBody().get("id").toString();

        var ordinaryList = api().get(reader, "/api/v1/guides", List.class);
        var ordinaryDetail = api().get(reader, "/api/v1/guides/" + draftId, Map.class);
        org.assertj.core.api.SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(ordinaryList.getStatusCode().value()).isEqualTo(200);
            softly.assertThat(ordinaryList.getBody().toString())
                    .contains(world.guideId().toString()).doesNotContain(draftId);
            softly.assertThat(ordinaryDetail.getStatusCode().value()).isEqualTo(404);
            softly.assertThat(ordinaryDetail.getBody()).doesNotContainKeys("sections", "labels");
        });
        assertThat(api().get(admin, "/api/v1/guides", List.class).getBody().toString()).contains(draftId);
        assertThat(api().get(admin, "/api/v1/guides/" + draftId, Map.class).getBody()).containsKeys("sections", "labels");
        assertThat(api().post(admin, "/api/v1/admin/guides/" + draftId + "/activate", Map.of(), Map.class)
                .getStatusCode().value()).isEqualTo(200);
        assertThat(api().get(reader, "/api/v1/guides/" + draftId, Map.class).getBody()).containsKeys("sections", "labels");
        assertThat(api().get(reader, "/api/v1/guides/" + world.guideId(), Map.class).getBody()).containsKeys("sections", "labels");
    }

    @Test
    void databaseRejectsASecondActiveGuide() throws Exception {
        var admin = admin();
        UUID original = fixtures.guide(UUID.fromString(admin.userId()));
        var draft = api().post(admin, "/api/v1/admin/guides", completeGuide(), Map.class);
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
            var draft = api().post(admin, "/api/v1/admin/guides", completeGuide(), Map.class);
            ids.add(draft.getBody().get("id").toString());
        }
        var ready = new CountDownLatch(ids.size());
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(ids.size())) {
            var futures = ids.stream().map(id -> pool.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
                return api().post(admin, "/api/v1/admin/guides/" + id + "/activate", Map.of(), Map.class);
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
        var draft = api().post(admin, "/api/v1/admin/guides", body, Map.class);
        assertThat(draft.getStatusCode().value()).isEqualTo(201);
        var activate = api().post(admin, "/api/v1/admin/guides/" + draft.getBody().get("id") + "/activate", Map.of(), Map.class);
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
        var response = api().post(admin, "/api/v1/admin/guides", body, Map.class);
        assertThat(response.getStatusCode().value()).as(defect + ": " + response.getBody()).isEqualTo(422);
        assertThat(jdbc.queryForObject("select count(*) from guide_version where version_code=?", Integer.class, body.get("versionCode"))).isZero();
    }

    @Test
    void newFormalTaskRejectsDraftAndRetiredGuideButHistoryKeepsItsOriginalVersion() throws Exception {
        World w = world("guide-task");
        String historic = createFormalTask(w, "历史任务").get("id").toString();
        var admin = admin();
        var draft = api().post(admin, "/api/v1/admin/guides", completeGuide(), Map.class);
        assertThat(draft.getStatusCode().value()).isEqualTo(201);
        String draftId = draft.getBody().get("id").toString();
        var taskBody = Map.of("name", "禁止草案", "scopeId", w.scopeId(), "guideVersionId", draftId,
                "kind", "FORMAL", "annotatorIds", List.of(w.annotatorAId(), w.annotatorBId()), "adjudicatorId", w.adjudicatorId());
        assertThat(api().post(login(w.creatorLogin()), "/api/v1/tasks", taskBody, Map.class).getStatusCode().value()).isEqualTo(422);
        assertThat(api().post(admin, "/api/v1/admin/guides/" + draftId + "/activate", Map.of(), Map.class).getStatusCode().value()).isEqualTo(200);
        assertThat(api().post(login(w.creatorLogin()), "/api/v1/tasks", taskBody, Map.class).getStatusCode().value()).isEqualTo(201);
        var oldBody = new LinkedHashMap<String, Object>(taskBody);
        oldBody.put("guideVersionId", w.guideId());
        assertThat(api().post(login(w.creatorLogin()), "/api/v1/tasks", oldBody, Map.class).getStatusCode().value()).isEqualTo(422);
        assertThat(api().get(login(w.creatorLogin()), "/api/v1/tasks/" + historic, Map.class).getBody().get("guideVersionId")).isEqualTo(w.guideId().toString());
    }
}
