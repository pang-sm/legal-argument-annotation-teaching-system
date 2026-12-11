package com.nju.lawarg;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class StructuredMetricIT extends SupportFlows {
    @Test
    void recordsAnImmutableCandidateAgainstFrozenSubmittedVersionsAndComparesPeriods() {
        var flow = prepareFlow("structured-metric", "SF", "SM");
        var adjudicator = login(flow.world().adjudicatorLogin());
        var annotator = login(flow.world().annotatorALogin());
        String adminLogin = uniqueLogin("structured-admin");
        fixtures.user(adminLogin, "ADMIN");
        var admin = login(adminLogin);
        String definitions = "/api/v1/admin/metric-definitions";
        String version = "ELEMENT_TEST_" + UUID.randomUUID().toString().substring(0, 8);
        var proposal = Map.of("versionCode", version, "algorithmCode", "ELEMENT_EXACT_V1");
        assertThat(api().post(annotator, definitions, proposal, Map.class).getStatusCode().value()).isEqualTo(403);
        var definition = api().post(admin, definitions, proposal, Map.class);
        assertThat(definition.getStatusCode().value()).as(String.valueOf(definition.getBody())).isEqualTo(200);

        String path = "/api/v1/tasks/" + flow.taskId() + "/structured-metrics";
        var draft = adjudicationDraft(adjudicator, flow.taskId());
        String roundId = String.valueOf(draft.get("comparisonRoundId"));
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Object id = definition.getBody().get("id");
        var input = Map.of("definitionId", id, "comparisonRoundId", roundId,
                "snapshotIds", List.of(flow.snapshotA(), flow.snapshotB()),
                "periodStart", today.minusDays(1), "periodEnd", today.plusDays(1));
        assertThat(api().get(annotator, path, Map.class).getStatusCode().value()).isEqualTo(403);
        var recorded = api().post(adjudicator, path, input, Map.class);
        assertThat(recorded.getStatusCode().value()).as(String.valueOf(recorded.getBody())).isEqualTo(200);
        assertThat(recorded.getBody()).containsEntry("confirmed", false)
                .containsEntry("denominator", flow.segmentIds().size());
        assertThat(((Number) recorded.getBody().get("numerator")).intValue()).isLessThan(flow.segmentIds().size());

        var approved = api().post(admin, definitions + "/" + id + "/confirm", Map.of(
                "approvalEvidence", "仅用于隔离测试的批准夹具", "approvedBy", "测试夹具", "approvedOn", today,
                "periodPolicy", "隔离测试区间", "thresholdPolicy", "隔离测试仅监测"), Map.class);
        assertThat(approved.getStatusCode().value()).as(String.valueOf(approved.getBody())).isEqualTo(200);
        var retry = api().post(adjudicator, path, input, Map.class);
        assertThat(retry.getBody()).containsEntry("id", recorded.getBody().get("id")).containsEntry("confirmed", false);
        var newPeriod = api().post(adjudicator, path, Map.of("definitionId", id, "comparisonRoundId", roundId,
                "snapshotIds", List.of(flow.snapshotB(), flow.snapshotA()), "periodStart", today, "periodEnd", today), Map.class);
        assertThat(newPeriod.getStatusCode().value()).as(String.valueOf(newPeriod.getBody())).isEqualTo(200);
        assertThat(newPeriod.getBody()).containsEntry("confirmed", true);

        String comparison = "/api/v1/admin/metric-periods?definitionId=" + id
                + "&startA=" + today.minusDays(1) + "&endA=" + today.plusDays(1)
                + "&startB=" + today + "&endB=" + today;
        var compared = api().get(admin, comparison, List.class);
        assertThat(compared.getStatusCode().value()).as(String.valueOf(compared.getBody())).isEqualTo(200);
        Map<?, ?> first = (Map<?, ?>) compared.getBody().getFirst();
        Map<?, ?> second = (Map<?, ?>) compared.getBody().getLast();
        assertThat(((Map<?, ?>) first.get("candidate")).get("sampleCount")).isEqualTo(1);
        assertThat(((Map<?, ?>) first.get("approved")).get("sampleCount")).isEqualTo(0);
        assertThat(((Map<?, ?>) second.get("candidate")).get("sampleCount")).isEqualTo(0);
        assertThat(((Map<?, ?>) second.get("approved")).get("sampleCount")).isEqualTo(1);

        var relVersion = api().post(admin, definitions, Map.of("versionCode", "REL_" + version,
                "algorithmCode", "RELATION_ROOT_JACCARD_V1"), Map.class);
        assertThat(relVersion.getStatusCode().value()).as(String.valueOf(relVersion.getBody())).isEqualTo(200);
        var relations = api().post(adjudicator, path, Map.of("definitionId", relVersion.getBody().get("id"),
                "comparisonRoundId", roundId, "snapshotIds", List.of(flow.snapshotA(), flow.snapshotB()),
                "periodStart", today, "periodEnd", today), Map.class);
        assertThat(relations.getStatusCode().value()).as(String.valueOf(relations.getBody())).isEqualTo(200);
        assertThat(relations.getBody()).containsEntry("stage", "RELATION").containsEntry("confirmed", false)
                .containsEntry("numerator", 1).containsEntry("denominator", 1);
    }
}
