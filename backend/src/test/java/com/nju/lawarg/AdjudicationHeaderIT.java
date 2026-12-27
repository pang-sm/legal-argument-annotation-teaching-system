package com.nju.lawarg;

import com.nju.lawarg.support.TestApi;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AdjudicationHeaderIT extends SupportFlows {

    @Test
    void graphConfirmationChecksDraftHeadersAndReplaysTheOriginalResponse() {
        var flow = prepareFlow("graph-contract", "SF", "SF");
        var adjudicator = login(flow.world().adjudicatorLogin());
        String base = "/api/v1/tasks/" + flow.taskId();
        String path = base + "/graph-confirmation";
        var draft = adjudicationDraft(adjudicator, flow.taskId());
        long revision = revision(draft);
        UUID operation = UUID.randomUUID();
        var body = Map.of("reason", "复核图示", "expectedSegVersionId", flow.segVersionId(),
                "expectedComparisonRoundId", draft.get("comparisonRoundId"));
        var legacyBody = Map.of("reason", "复核图示", "expectedSegVersionId", flow.segVersionId(),
                "expectedRevision", revision, "operationId", operation);

        var missing = api().post(adjudicator, path, legacyBody, Map.class);
        assertThat(missing.getStatusCode().value()).isEqualTo(428);
        assertThat(missing.getBody()).containsEntry("code", "MISSING_IF_MATCH");
        assertMissingOperation(adjudicator, path, body, revision);
        assertThat(api().postWrite(adjudicator, path, legacyBody, revision, operation, Map.class)
                .getStatusCode().value()).isEqualTo(400);
        assertThat(api().postWrite(adjudicator, path, body, revision - 1, operation, Map.class)
                .getStatusCode().value()).isEqualTo(412);

        var accepted = api().postWrite(adjudicator, path, body, revision, operation, Map.class);
        assertThat(accepted.getStatusCode().value()).as("%s", accepted.getBody()).isEqualTo(200);
        assertThat(accepted.getBody()).containsEntry("graphConfirmed", true);
        assertThat(accepted.getHeaders().getETag()).isEqualTo("\"" + (revision + 1) + "\"");

        adoptElement(adjudicator, flow.taskId(), flow.snapshotA(), flow.segmentIds().getFirst(), "复核后修改");
        var replay = api().postWrite(adjudicator, path, body, revision, operation, Map.class);
        assertThat(replay.getStatusCode().value()).isEqualTo(200);
        assertThat(replay.getBody()).isEqualTo(accepted.getBody());
        assertThat(replay.getHeaders().getETag()).isEqualTo(accepted.getHeaders().getETag());
        assertThat(adjudicationDraft(adjudicator, flow.taskId())).containsEntry("graphConfirmed", false);

        var conflict = api().postWrite(adjudicator, path, body, revision + 1, operation, Map.class);
        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(conflict.getBody()).containsEntry("code", "IDEMPOTENCY_CONFLICT");
        assertThat(api().postWrite(login(flow.world().annotatorALogin()), path, body, revision, operation, Map.class)
                .getStatusCode().value()).isEqualTo(403);

        assertThat(jdbc.update("update operation_receipt set scope_kind = 'TASK' where operation_id = ?", operation))
                .isEqualTo(1);
        var historicalReplay = api().postWrite(adjudicator, path, body, revision, operation, Map.class);
        assertThat(historicalReplay.getStatusCode().value()).isEqualTo(200);
        assertThat(historicalReplay.getBody()).isEqualTo(accepted.getBody());
        assertThat(historicalReplay.getHeaders().getETag()).isEqualTo(accepted.getHeaders().getETag());
    }

    @Test
    void comparisonFreezeChecksTaskHeadersAndReplaysTheOriginalRound() {
        var flow = prepareUnfrozenFlow("freeze-contract", "SF", "SF");
        var adjudicator = login(flow.world().adjudicatorLogin());
        String base = "/api/v1/tasks/" + flow.taskId();
        String path = base + "/comparison-rounds";
        long revision = revision(api().get(adjudicator, base, Map.class).getBody());
        UUID operation = UUID.randomUUID();
        List<String> sources = List.of(flow.snapshotA(), flow.snapshotB());
        var legacyBody = Map.of("snapshotIds", sources, "expectedTaskRevision", revision, "operationId", operation);
        var body = Map.of("snapshotIds", sources);

        var missing = api().post(adjudicator, path, legacyBody, Map.class);
        assertThat(missing.getStatusCode().value()).isEqualTo(428);
        assertThat(missing.getBody()).containsEntry("code", "MISSING_IF_MATCH");
        assertMissingOperation(adjudicator, path, body, revision);
        assertThat(api().postWrite(adjudicator, path, legacyBody, revision, operation, Map.class)
                .getStatusCode().value()).isEqualTo(400);
        assertThat(api().postWrite(adjudicator, path, body, revision - 1, operation, Map.class)
                .getStatusCode().value()).isEqualTo(412);

        var accepted = api().postWrite(adjudicator, path, body, revision, operation, Map.class);
        assertThat(accepted.getStatusCode().value()).as("%s", accepted.getBody()).isEqualTo(200);
        assertThat(accepted.getHeaders().getETag())
                .isEqualTo(api().get(adjudicator, base, Map.class).getHeaders().getETag());

        var replay = api().postWrite(adjudicator, path, Map.of("snapshotIds", sources.reversed()), revision, operation, Map.class);
        assertThat(replay.getStatusCode().value()).isEqualTo(200);
        assertThat(replay.getBody()).isEqualTo(accepted.getBody());
        assertThat(replay.getHeaders().getETag()).isEqualTo(accepted.getHeaders().getETag());

        var conflict = api().postWrite(adjudicator, path, body, revision + 1, operation, Map.class);
        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(conflict.getBody()).containsEntry("code", "IDEMPOTENCY_CONFLICT");
        assertThat(api().postWrite(login(flow.world().annotatorALogin()), path, body, revision, operation, Map.class)
                .getStatusCode().value()).isEqualTo(403);

        assertThat(jdbc.update("update operation_receipt set scope_kind = 'TASK' where operation_id = ?", operation))
                .isEqualTo(1);
        var historicalReplay = api().postWrite(adjudicator, path, body, revision, operation, Map.class);
        assertThat(historicalReplay.getStatusCode().value()).isEqualTo(200);
        assertThat(historicalReplay.getBody()).isEqualTo(accepted.getBody());
        assertThat(historicalReplay.getHeaders().getETag()).isEqualTo(accepted.getHeaders().getETag());
    }

    @Test
    void snapshotWithdrawalChecksTaskHeadersAndReplaysWithoutWritingAgain() {
        var flow = prepareFlow("withdraw-contract", "SF", "SF");
        var adjudicator = login(flow.world().adjudicatorLogin());
        String base = "/api/v1/tasks/" + flow.taskId();
        String path = base + "/snapshots/" + flow.snapshotA() + "/withdrawal";
        long revision = revision(api().get(adjudicator, base, Map.class).getBody());
        UUID operation = UUID.randomUUID();
        var body = Map.of("reason", "撤回来源");
        var blank = api().postWrite(adjudicator, path, Map.of("reason", "\u00a0\u202f"),
                revision, operation, Map.class);
        assertThat(blank.getStatusCode().value()).isEqualTo(400);
        assertThat(blank.getBody()).containsEntry("code", "MISSING_REASON");

        assertThat(api().post(adjudicator, path, body, Map.class).getStatusCode().value()).isEqualTo(428);
        assertMissingOperation(adjudicator, path, body, revision);
        assertThat(api().postWrite(adjudicator, path, body, revision - 1, operation, Map.class)
                .getStatusCode().value()).isEqualTo(412);
        assertThat(api().postWrite(login(flow.world().annotatorBLogin()), path, body, revision, operation, Map.class)
                .getStatusCode().value()).isEqualTo(404);

        var accepted = api().postWrite(adjudicator, path, body, revision, operation, Map.class);
        assertThat(accepted.getStatusCode().value()).as("%s", accepted.getBody()).isEqualTo(204);
        assertThat(accepted.getHeaders().getETag()).isEqualTo("\"" + (revision + 1) + "\"");
        var replay = api().postWrite(adjudicator, path, body, revision, operation, Map.class);
        assertThat(replay.getStatusCode().value()).isEqualTo(204);
        assertThat(replay.getHeaders().getETag()).isEqualTo(accepted.getHeaders().getETag());
        assertThat(api().get(adjudicator, base, Map.class).getHeaders().getETag())
                .isEqualTo(accepted.getHeaders().getETag());
        assertThat(jdbc.queryForObject("select count(*) from audit_event where operation_id = ?",
                Integer.class, operation)).isEqualTo(1);

        var conflict = api().postWrite(adjudicator, path, Map.of("reason", "不同理由"), revision, operation, Map.class);
        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(conflict.getBody()).containsEntry("code", "IDEMPOTENCY_CONFLICT");
    }

    private void assertMissingOperation(TestApi.Session actor, String path, Object body, long revision) {
        var headers = api().headers(actor, true);
        headers.setIfMatch("\"" + revision + "\"");
        var missing = rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
        assertThat(missing.getStatusCode().value()).isEqualTo(428);
        assertThat(missing.getBody()).containsEntry("code", "MISSING_OPERATION_ID");
    }
}
