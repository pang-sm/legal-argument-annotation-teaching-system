package com.nju.lawarg;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 跨任务引用必须被阻断：快照、片段、裁定来源都不能跨任务使用。 */
class CrossTaskConstraintIT extends SupportFlows {

    @Test
    void cannotAdoptSnapshotFromAnotherTask() {
        Flow first = prepareFlow("cross-a", "SF", "SF");
        Flow second = prepareFlow("cross-b", "SF", "SF");
        var adjudicator = login(second.world().adjudicatorLogin());
        // 试图用另一任务的快照作为裁定来源
        ResponseEntity<Map> response = decide(adjudicator, second.taskId(), Map.of(
                "targetKind", "ELEMENT",
                "targetKey", second.segmentIds().get(0),
                "sourceSnapshotId", first.snapshotA(),
                "sourceItemId", first.segmentIds().get(0),
                "action", "ADOPT",
                "reason", "跨任务采纳"));
        assertThat(response.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void cannotReferenceSegmentFromAnotherTaskInDraft() {
        Flow first = prepareFlow("cross-c", "SF", "SF");
        Flow second = prepareFlow("cross-d", "SF", "SF");
        var session = login(second.world().annotatorALogin());
        String foreignSegment = first.segmentIds().get(0);
        ResponseEntity<Map> response = saveDraft(second.world().annotatorALogin(), second.taskId(),
                List.of(Map.of("segmentId", foreignSegment, "labelCode", "SF")), List.of(), List.of(), 1);
        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody().get("code")).isEqualTo("UNKNOWN_SEGMENT");
    }

    @Test
    void cannotCompareSnapshotsFromDifferentTasks() {
        Flow first = prepareFlow("cross-e", "SF", "SF");
        Flow second = prepareFlow("cross-f", "SF", "SF");
        var adjudicator = login(second.world().adjudicatorLogin());
        ResponseEntity<Map> response = api().post(adjudicator,
                "/api/v1/tasks/" + second.taskId() + "/comparisons",
                Map.of("snapshotIds", List.of(first.snapshotA(), second.snapshotA())), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(404);
    }
}
