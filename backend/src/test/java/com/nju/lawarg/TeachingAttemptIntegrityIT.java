package com.nju.lawarg;

import com.nju.lawarg.support.AbstractFlowIT;
import com.nju.lawarg.support.TestApi;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TeachingAttemptIntegrityIT extends AbstractFlowIT {

    private record Activity(String path, UUID segmentation, TestApi.Session teacher, TestApi.Session learner) {}

    private Activity activity() {
        String teacher = uniqueLogin("attempt-teacher"), learner = uniqueLogin("attempt-learner");
        fixtures.user(teacher, "TEACHER");
        UUID student = fixtures.user(learner, "STUDENT");
        UUID creator = fixtures.user(uniqueLogin("attempt-creator"), "CREATOR");
        UUID guide = fixtures.guide(creator);
        var document = fixtures.document(creator, "乙".repeat(60), true);
        var demo = publishTeachingDemo(creator, document.scopeId(), guide, document.text(), spans(20, 40, 60));
        var owner = login(teacher);
        UUID id = teachingActivity(owner, "试标一致性", demo, List.of(student));
        return new Activity("/api/v1/activities/" + id, demo.segmentation(), owner, login(learner));
    }

    @Test
    void duplicateElementCannotOverrideTheLabelUsedForRelationValidation() {
        var a = activity();
        var elements = List.of(Map.of("segmentKey", "S1", "labelCode", "SF"),
                Map.of("segmentKey", "S1", "labelCode", ""));
        var response = api().put(a.learner(), a.path() + "/attempts/me", Map.of(
                "segVersionId", a.segmentation(), "payload", Map.of("schemaVersion", "1.0",
                        "elements", elements, "relationNodes", List.of(), "roots", List.of())), 0L, Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody()).containsEntry("code", "DUPLICATE_ELEMENT");
        assertThat(api().get(a.learner(), a.path() + "/attempts/me", Map.class).getBody())
                .containsEntry("revision", "0");
    }

    @Test
    void nullEntriesInAttemptListsAreRejectedBeforeCreatingADraft() {
        var a = activity();
        for (var payload : List.of(
                Map.of("elements", Collections.singletonList(null)),
                Map.of("relationNodes", Collections.singletonList(null)),
                Map.of("relationNodes", List.of(Map.of("id", "r", "kind", "S", "args", Collections.singletonList(null)))))) {
            var response = api().put(a.learner(), a.path() + "/attempts/me",
                    Map.of("segVersionId", a.segmentation(), "payload", payload), 0L, Map.class);
            assertThat(response.getStatusCode().value()).as("%s", payload).isEqualTo(422);
        }
    }

    @Test
    void acceptedRelationKindUsesTheValidatorsCanonicalFormInFeedbackAndSummary() {
        var a = activity();
        var item = Map.of("itemKey", "REL", "dimension", "RELATION_KEY",
                "expectedValue", Map.of("canonicalKey", "J(P:S1,P:S2)"));
        var key = teachingActivityWrite(a.teacher(), a.path(), "/answer-keys", HttpMethod.POST,
                Map.of("items", List.of(item), "publish", true));
        assertThat(key.getStatusCode().value()).isEqualTo(201);

        String id = UUID.randomUUID().toString();
        var relation = Map.of("id", id, "kind", " j ", "args",
                List.of(Map.of("segmentKey", "S2"), Map.of("segmentKey", "S1")));
        var payload = Map.of("schemaVersion", "1.0", "elements", List.of(
                        Map.of("segmentKey", "S1", "labelCode", "SF"),
                        Map.of("segmentKey", "S2", "labelCode", "SM")),
                "relationNodes", List.of(relation), "roots", List.of(id));
        var saved = api().put(a.learner(), a.path() + "/attempts/me",
                Map.of("segVersionId", a.segmentation(), "payload", payload), 0L, Map.class);
        assertThat(saved.getStatusCode().value()).as("%s", saved.getBody()).isEqualTo(200);
        var submitted = api().postWrite(a.learner(), a.path() + "/attempts/submit",
                Map.of("segVersionId", a.segmentation()), 1L, Map.class);
        assertThat(submitted.getStatusCode().value()).isEqualTo(200);
        var feedbackPath = "/api/v1/training-snapshots/" + submitted.getBody().get("snapshotId") + "/feedback";
        List<Map<String, Object>> feedback = api().get(a.learner(), feedbackPath, List.class).getBody();
        assertThat(feedback).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("correct", true).containsEntry("actual", "J(P:S1,P:S2)"));
        List<Map<String, Object>> rows = (List<Map<String, Object>>) api().get(a.teacher(), a.path() + "/summary",
                Map.class).getBody().get("rows");
        assertThat(rows).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("correct", 1).containsEntry("comparable", 1));
    }
}
