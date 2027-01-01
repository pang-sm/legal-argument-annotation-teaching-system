package com.nju.lawarg;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AdjudicationProvenanceIT extends SupportFlows {

    @Test
    void independentRelabelCannotClaimAnUnverifiedSourceItem() {
        var flow = prepareFlow("relabel-source", "SF", "SF");
        var actor = login(flow.world().adjudicatorLogin());
        var before = adjudicationDraft(actor, flow.taskId());

        var response = decide(actor, flow.taskId(), Map.of(
                "action", "RELABEL", "targetKind", "ELEMENT", "targetKey", flow.segmentIds().getFirst(),
                "newValue", Map.of("labelCode", "GF"), "reason", "独立重标",
                "sourceSnapshotId", flow.snapshotB(), "sourceItemId", "nonexistent-item"));

        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody().get("code")).isEqualTo("UNEXPECTED_DECISION_SOURCE");
        var after = adjudicationDraft(actor, flow.taskId());
        assertThat(revision(after)).isEqualTo(revision(before));
        assertThat((List<?>) after.get("decisions")).isEmpty();
    }

    @Test
    void graphConfirmationCannotAttachAnUnrelatedPreviousDecision() {
        var flow = prepareFlow("graph-previous", "SF", "SF");
        var actor = login(flow.world().adjudicatorLogin());
        var draft = adoptElement(actor, flow.taskId(), flow.snapshotA(), flow.segmentIds().getFirst(), "采纳要素");
        var element = (Map<?, ?>) ((List<?>) draft.get("decisions")).getFirst();

        var response = decide(actor, flow.taskId(), Map.of(
                "action", "CONFIRM_GRAPH", "reason", "复核图示", "previousDecisionId", element.get("id")));

        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody().get("code")).isEqualTo("UNEXPECTED_PREVIOUS_DECISION");
        var after = adjudicationDraft(actor, flow.taskId());
        assertThat(revision(after)).isEqualTo(revision(draft));
        assertThat(after.get("graphConfirmed")).isEqualTo(false);
    }
}
