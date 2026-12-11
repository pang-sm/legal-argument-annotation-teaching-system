package com.nju.lawarg;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Regression tests for authorization, version isolation and adjudication failure paths. */
class BackendHardeningIT extends SupportFlows {

    @Test
    void staleVersionedSaveCannotReplaceCurrentDraft() {
        Flow flow = prepareFlow("stale-save", "SF", "SF");
        var before = getDraft(flow.world().annotatorALogin(), flow.taskId());
        var response = api().put(login(flow.world().annotatorALogin()),
                "/api/v1/tasks/" + flow.taskId() + "/drafts/me", Map.of(
                        "segVersionId", UUID.randomUUID().toString(), "guideVersionId", flow.world().guideId(),
                        "elements", List.of(), "relationNodes", List.of(), "roots", List.of()),
                revision(before), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody().get("code")).isEqualTo("STALE_SEGMENTATION");
        assertThat(getDraft(flow.world().annotatorALogin(), flow.taskId()).get("elements"))
                .isEqualTo(before.get("elements"));
    }

    @Test
    void firstSaveMustUseRevisionZero() {
        Flow flow = prepareFlow("initial-cas", "SF", "SF");
        // Remove only a mutable draft; immutable personal submissions remain as evidence.
        jdbc.update("delete from annotation_draft where task_id=? and owner_id=?", flow.taskId(), flow.world().annotatorAId());
        var response = saveDraft(flow.world().annotatorALogin(), flow.taskId(), List.of(), List.of(), List.of(), 7);
        assertThat(response.getStatusCode().value()).isEqualTo(412);
        assertThat(response.getBody().get("code")).isEqualTo("STALE_REVISION");
        assertThat(response.getBody().get("latestRevision")).isEqualTo(0);
    }

    @Test
    void creatorCannotConfirmAnotherCreatorsDocumentScope() {
        World world = world("scope-owner");
        var other = fixtures.document(world.creatorId(), "原始证据", false);
        String outsider = uniqueLogin("other-creator");
        fixtures.user(outsider, "CREATOR");
        var response = api().post(login(outsider), "/api/v1/documents/" + other.documentId() + "/scopes",
                Map.of("revisionId", other.revisionId(), "startCp", 0, "endCp", 2), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void scopeRouteMustMatchRevisionDocument() {
        World world = world("scope-route");
        var document = fixtures.document(world.creatorId(), "原始证据", false);
        var response = api().post(login(world.creatorLogin()),
                "/api/v1/documents/" + UUID.randomUUID() + "/scopes",
                Map.of("revisionId", document.revisionId(), "startCp", 0, "endCp", 2), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void creatorCannotCreateTaskOnAnotherCreatorsPrivateScope() {
        World world = world("task-owner");
        String outsider = uniqueLogin("task-outsider");
        fixtures.user(outsider, "CREATOR");
        var response = api().post(login(outsider), "/api/v1/tasks", Map.of(
                "name", "跨用户任务", "scopeId", world.scopeId(), "guideVersionId", world.guideId(),
                "kind", "FORMAL", "annotatorIds", List.of(world.annotatorAId(), world.annotatorBId()),
                "adjudicatorId", world.adjudicatorId()), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(404);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ANNOTATOR", "ADJUDICATOR", "CREATOR"})
    void revokedBusinessRoleImmediatelyStopsTaskOperations(String role) {
        World world = world("role-revoke");
        UUID taskId = UUID.fromString(createFormalTask(world, "角色撤销").get("id").toString());
        String actorLogin = switch (role) {
            case "ANNOTATOR" -> world.annotatorALogin();
            case "CREATOR" -> world.creatorLogin();
            default -> world.adjudicatorLogin();
        };
        UUID actorId = switch (role) {
            case "ANNOTATOR" -> world.annotatorAId();
            case "CREATOR" -> world.creatorId();
            default -> world.adjudicatorId();
        };
        var session = login(actorLogin);
        jdbc.update("update role_grant set revoked_at = now() where user_id = ? and role_code = ?",
                actorId, role);
        String route = switch (role) {
            case "ANNOTATOR" -> "/segmentation-proposals/me";
            case "CREATOR" -> "";
            default -> "/adjudication-draft";
        };
        assertThat(api().get(session, "/api/v1/tasks/" + taskId + route, Map.class)
                .getStatusCode().value()).isEqualTo("CREATOR".equals(role) ? 404 : 403);
    }

    @Test
    void personalExportCannotBeDownloadedByAnotherTaskMember() {
        Flow flow = prepareFlow("private-export", "SF", "SF");
        var exported = api().post(login(flow.world().annotatorALogin()),
                "/api/v1/tasks/" + flow.taskId() + "/exports",
                Map.of("snapshotId", flow.snapshotA(), "format", "JSON"), Map.class);
        assertThat(exported.getStatusCode().value()).isEqualTo(201);
        var response = api().get(login(flow.world().annotatorBLogin()),
                "/api/v1/files/" + exported.getBody().get("fileId") + "/download", String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(404);
        var records = api().get(login(flow.world().annotatorBLogin()),
                "/api/v1/tasks/" + flow.taskId() + "/exports", Map.class);
        assertThat((List<?>) records.getBody().get("items")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"kind\":\"INVALID\",\"args\":[]}",
            "{\"kind\":\"S\",\"args\":[{\"segmentId\":\"bad\"}]}"})
    void malformedRelabelIsRejectedWithoutAppendingDecision(String json) throws Exception {
        Flow flow = prepareFlow("bad-relabel", "SF", "SF");
        var response = decide(login(flow.world().adjudicatorLogin()), flow.taskId(), Map.of(
                "action", "RELABEL", "targetKind", "RELATION", "reason", "测试非法结构",
                "newValue", com.nju.lawarg.common.Json.mapper().readTree(json)));
        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(jdbc.queryForObject("select count(*) from adjudication_decision where task_id = ?",
                Integer.class, flow.taskId())).isZero();
    }

    @Test
    void unresolvedRelabelDependencyCannotDisappearFromFinalResult() {
        Flow flow = prepareFlow("missing-child", "SF", "SF");
        var response = decide(login(flow.world().adjudicatorLogin()), flow.taskId(), Map.of(
                "action", "RELABEL", "targetKind", "RELATION", "reason", "未知子关系",
                "newValue", Map.of("kind", "S", "args", List.of(
                        Map.of("childKey", "S(P:unknown,P:unknown2)"),
                        Map.of("segmentId", flow.segmentIds().get(0))))));
        assertThat(response.getStatusCode().value()).isEqualTo(422);
    }

    @Test
    void staleSnapshotIsNotReportedValid() {
        Flow flow = prepareFlow("stale-view", "SF", "SF");
        jdbc.update("insert into version_validity(id,object_kind,object_id,state,changed_by) "
                        + "values (?, 'ANNOTATION_SNAPSHOT', ?, 'STALE', ?)", UUID.randomUUID(),
                UUID.fromString(flow.snapshotA()), flow.world().adjudicatorId());
        var response = api().get(login(flow.world().adjudicatorLogin()),
                "/api/v1/tasks/" + flow.taskId() + "/snapshots/" + flow.snapshotA(), Map.class);
        assertThat(response.getBody().get("valid")).isEqualTo(false);
    }

    @Test
    void newSegmentationDoesNotInheritOldAdjudicationDecisions() {
        Flow flow = prepareFlow("new-seg-draft", "SF", "SF");
        var adjudicator = login(flow.world().adjudicatorLogin());
        adoptElement(adjudicator, flow.taskId(), flow.snapshotA(), flow.segmentIds().get(0), "旧版本决定");
        var metric = recordMetric(adjudicator, flow.taskId(), flow.definitionId(),
                List.of(flow.proposalA(), flow.proposalB()));
        var result = confirmUnified(adjudicator, flow.taskId(), List.of(flow.proposalA(), flow.proposalB()),
                spans(10, 30, 60), UUID.fromString(metric.getBody().get("id").toString()));
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        var draft = adjudicationDraft(adjudicator, flow.taskId());
        assertThat((List<?>) draft.get("elements")).isEmpty();
        assertThat(draft.get("graphConfirmed")).isEqualTo(false);
    }
}
