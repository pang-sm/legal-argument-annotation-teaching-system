package com.nju.lawarg;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class IdentityComparisonIT extends SupportFlows {
    @Test
    void frozenDecisionStillAddressesTheNormalizedTargetAndExportsOriginalEvidence() {
        var flow = prepareUnfrozenFlow("identity-representative", "SF", "SF");
        var adjudicator = login(flow.world().adjudicatorLogin());
        String first = flow.segmentIds().getFirst();
        String representative = flow.segmentIds().get(1);
        String last = flow.segmentIds().getLast();
        String sourceRoot = UUID.randomUUID().toString();
        String a = submitIdentitySupport(flow, flow.world().annotatorALogin(), sourceRoot, first);
        String b = submitIdentitySupport(flow, flow.world().annotatorBLogin(), UUID.randomUUID().toString(), representative);
        var frozen = freeze(adjudicator, flow.taskId(), List.of(a, b));
        assertThat(frozen.getStatusCode().value()).isEqualTo(200);
        UUID round = UUID.fromString(frozen.getBody().get("id").toString());

        String oldKey = "S(P:" + first + ",P:" + last + ")";
        String comparisonKey = "S(P:" + representative + ",P:" + last + ")";
        UUID oldDecision = UUID.randomUUID();
        jdbc.update("""
                insert into adjudication_decision(id, task_id, seg_version_id, target_kind, target_key,
                    source_snapshot_id, source_item_id, action, reason, decided_by, comparison_round_id)
                values(?, ?, ?, 'RELATION', ?, ?, ?, 'EXCLUDE', '历史原始关系键', ?, ?)
                """, oldDecision, flow.taskId(), flow.segVersionId(), oldKey, UUID.fromString(a), sourceRoot,
                flow.world().adjudicatorId(), round);

        String task = "/api/v1/tasks/" + flow.taskId();
        var report = api().post(adjudicator, task + "/comparisons", Map.of(), JsonNode.class).getBody();
        assertThat(report.at("/differences/0/report/relationDiffs").size()).isZero();
        var draftResponse = api().get(adjudicator, task + "/adjudication-draft", JsonNode.class);
        assertThat(draftResponse.getStatusCode().value()).isEqualTo(200);
        var draft = draftResponse.getBody();
        JsonNode support = byField(draft.path("relationTargets"), "targetKey", comparisonKey);
        assertThat(support.path("status").asText()).isEqualTo("EXCLUDED");
        assertThat(support.path("decisionId").asText()).isEqualTo(oldDecision.toString());
        assertThat(support.path("sources").size()).isEqualTo(2);
        assertThat(draft.at("/decisions/0/targetKey").asText()).isEqualTo(oldKey);

        var result = api().get(adjudicator, task + "/results/" + a, JsonNode.class).getBody();
        var json = result.path("result");
        JsonNode saved = byField(json.path("relationNodes"), "id", sourceRoot);
        assertThat(saved.at("/args/0/segmentId").asText()).isEqualTo(representative);
        assertThat(saved.at("/originalArgs/0/segmentId").asText()).isEqualTo(first);
        assertThat(json.path("propositionRoles").path(representative).asText()).isEqualTo("PREMISE");
        assertThat(result.path("svg").asText()).contains("P1/P2");

        var revoked = api().postWrite(adjudicator, "/api/v1/decisions/" + oldDecision + "/revoke",
                Map.of("reason", "重新裁定"), draft.path("revision").asLong(), JsonNode.class);
        assertThat(revoked.getStatusCode().value()).as(String.valueOf(revoked.getBody())).isEqualTo(200);
        assertThat(byField(revoked.getBody().path("relationTargets"), "targetKey", comparisonKey)
                .path("status").asText()).isEqualTo("REVOKED");
    }

    private String submitIdentitySupport(Flow flow, String author, String root, String member) {
        var ids = flow.segmentIds();
        String identity = UUID.randomUUID().toString();
        var labels = ids.stream().map(id -> Map.<String, Object>of("segmentId", id, "labelCode", "SF")).toList();
        var nodes = List.of(relation(identity, "I", List.of(argSegment(ids.get(0)), argSegment(ids.get(1)))),
                relation(root, "S", List.of(argSegment(member), argSegment(ids.getLast()))));
        var saved = saveDraft(author, flow.taskId(), labels, nodes, List.of(identity, root), 1);
        assertThat(saved.getStatusCode().value()).as(String.valueOf(saved.getBody())).isEqualTo(200);
        var submitted = submitAnnotation(author, flow.taskId(), revision(saved.getBody()), flow.segVersionId());
        assertThat(submitted.getStatusCode().value()).as(String.valueOf(submitted.getBody())).isEqualTo(200);
        return submitted.getBody().get("snapshotId").toString();
    }

    private static JsonNode byField(JsonNode array, String field, String value) {
        for (JsonNode item : array) {
            if (value.equals(item.path(field).asText())) return item;
        }
        throw new AssertionError("missing " + field + "=" + value);
    }
}
