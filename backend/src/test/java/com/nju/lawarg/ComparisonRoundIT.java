package com.nju.lawarg;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ComparisonRoundIT extends SupportFlows {
    @Test
    void explicitFreezeSelectsLatestPerAuthorAndDoesNotFollowNewSubmission() {
        var flow = prepareUnfrozenFlow("round", "SF", "SM");
        var adjudicator = login(flow.world().adjudicatorLogin());
        var sourceAuthor = flow.world().annotatorALogin();
        String path = "/api/v1/tasks/" + flow.taskId() + "/comparison-rounds";
        var before = api().get(adjudicator, path, Map.class);
        assertThat(before.getStatusCode().value()).isEqualTo(200);
        assertThat(before.getBody().get("currentRound")).isNull();
        var repeat = submitAnnotation(sourceAuthor, 1, flow);
        assertThat(repeat).isNotEqualTo(flow.snapshotA());
        assertThat(adjudicationDraft(adjudicator, flow.taskId()).get("submissions")).isEqualTo(List.of());
        assertThat(freeze(adjudicator, flow.taskId(), List.of(flow.snapshotA(), flow.snapshotB()))
                .getStatusCode().value()).isEqualTo(409);

        var frozen = freeze(adjudicator, flow.taskId(), List.of(repeat, flow.snapshotB()));
        assertThat(frozen.getStatusCode().value()).as(String.valueOf(frozen.getBody())).isEqualTo(200);
        var firstProjection = api().get(adjudicator, path, Map.class);
        String later = submitAnnotation(sourceAuthor, 1, flow);
        assertThat(later).isNotEqualTo(repeat);
        var headers = api().headers(adjudicator, false);
        headers.setIfNoneMatch("\"" + firstProjection.getBody().get("taskRevision") + "\"");
        var refreshed = rest.exchange(path, org.springframework.http.HttpMethod.GET,
                new org.springframework.http.HttpEntity<>(headers), Map.class);
        assertThat(refreshed.getStatusCode().value()).isEqualTo(200);
        assertThat(refreshed.getHeaders().getCacheControl()).contains("no-store");
        var current = refreshed.getBody();
        assertThat(current.get("taskRevision")).isEqualTo(firstProjection.getBody().get("taskRevision"));
        assertThat(((Number) current.get("newerSubmissionCount")).intValue()).isEqualTo(1);
        assertThat(String.valueOf(adjudicationDraft(adjudicator, flow.taskId()).get("submissions")))
                .contains(repeat, flow.snapshotB()).doesNotContain(later, flow.snapshotA());
    }

    @Test
    void thirdAuthorParticipatesInAllPairsAndCanBeAdopted() {
        var flow = prepareUnfrozenFlow("three-sources", "SF", "SF");
        var adjudicator = login(flow.world().adjudicatorLogin());
        String thirdLogin = uniqueLogin("annotator-third");
        UUID thirdId = fixtures.user(thirdLogin, "ANNOTATOR");
        String path = "/api/v1/tasks/" + flow.taskId();
        var members = changeTaskMembers(login(flow.world().creatorLogin()), path, Map.of(
                "annotatorIds", List.of(flow.world().annotatorAId(), flow.world().annotatorBId(), thirdId),
                "adjudicatorId", flow.world().adjudicatorId()));
        assertThat(members.getStatusCode().value()).isEqualTo(200);
        var saved = saveDraft(thirdLogin, flow.taskId(), flow.segmentIds().stream()
                .map(id -> Map.<String, Object>of("segmentId", id, "labelCode", "GF")).toList(),
                List.of(), List.of(), 0L);
        assertThat(saved.getStatusCode().value()).as(String.valueOf(saved.getBody())).isEqualTo(200);
        String third = submitAnnotation(thirdLogin, revision(saved.getBody()), flow);
        var frozen = freeze(adjudicator, flow.taskId(), List.of(flow.snapshotA(), flow.snapshotB(), third));
        assertThat(frozen.getStatusCode().value()).as(String.valueOf(frozen.getBody())).isEqualTo(200);
        var staleComparison = api().post(adjudicator, path + "/comparisons",
                Map.of("segVersionId", UUID.randomUUID()), Map.class);
        assertThat(staleComparison.getStatusCode().value()).isEqualTo(409);
        var compare = api().post(adjudicator, path + "/comparisons",
                Map.of("segVersionId", flow.segVersionId()), Map.class);
        assertThat(compare.getStatusCode().value()).isEqualTo(200);
        assertThat(compare.getBody().get("comparisonRoundId")).isEqualTo(frozen.getBody().get("id"));
        assertThat((List<?>) compare.getBody().get("differences")).hasSize(3);
        assertThat((List<?>) compare.getBody().get("submissions")).hasSize(3);
        var adopted = adoptElement(adjudicator, flow.taskId(), third, flow.segmentIds().getFirst(), "采纳第三份提交");
        assertThat(String.valueOf(adopted.get("elements"))).contains("labelCode=GF");
        var attempt = api().get(login(thirdLogin), path + "/comparison-rounds", Map.class);
        assertThat(attempt.getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void frozenRelationNeedsExplicitDecisionAndAnExclusionDoesNotBecomeAGraphRoot() {
        var flow = prepareFlow("exclude", "SF", "SM");
        var adjudicator = login(flow.world().adjudicatorLogin());
        var current = adjudicationDraft(adjudicator, flow.taskId());
        var relations = (List<?>) current.get("relationTargets");
        assertThat(relations).hasSize(1);
        String key = String.valueOf(((Map<?, ?>) relations.getFirst()).get("targetKey"));
        var draft = decide(adjudicator, flow.taskId(), Map.of(
                "targetKind", "RELATION", "targetKey", key, "sourceSnapshotId", flow.snapshotA(),
                "sourceItemId", flow.relationNodeA(), "action", "EXCLUDE", "reason", "合成验收用例",
                "expectedRevision", revision(current)));
        assertThat(draft.getStatusCode().value()).as(String.valueOf(draft.getBody())).isEqualTo(200);
        assertThat(draft.getBody().get("roots")).isEqualTo(List.of());
        assertThat(String.valueOf(draft.getBody().get("relationTargets"))).contains("EXCLUDED");
    }

    @Test
    void replacedMembersCannotFreezePreviousAuthorsButExitDoesNotUndoAnExistingFreeze() {
        var replaced = prepareUnfrozenFlow("removed-before-freeze", "SF", "SF");
        var other = prepareFlow("removed-after-freeze", "SF", "SF");
        for (Flow flow : List.of(replaced, other)) {
            UUID nextA = fixtures.user(uniqueLogin("replacement-a"), "ANNOTATOR");
            UUID nextB = fixtures.user(uniqueLogin("replacement-b"), "ANNOTATOR");
            String path = "/api/v1/tasks/" + flow.taskId();
            var membership = changeTaskMembers(login(flow.world().creatorLogin()), path,
                    Map.of("annotatorIds", List.of(nextA, nextB), "adjudicatorId", flow.world().adjudicatorId()));
            assertThat(membership.getStatusCode().value()).isEqualTo(200);
            var adjudicator = login(flow.world().adjudicatorLogin());
            var attempted = freeze(adjudicator, flow.taskId(), List.of(flow.snapshotA(), flow.snapshotB()));
            assertThat(attempted.getStatusCode().value()).isEqualTo(409);
            assertThat(attempted.getBody().get("code")).isEqualTo("COMPARISON_SOURCE_CHANGED");
            var own = api().get(login(flow.world().annotatorALogin()), path + "/drafts/me", Map.class);
            assertThat(own.getStatusCode().value()).isEqualTo(403);

            var comparison = api().get(adjudicator, path + "/comparison-rounds", Map.class).getBody();
            assertThat(String.valueOf(comparison.get("candidates"))).contains(nextA.toString(), nextB.toString())
                    .doesNotContain(flow.world().annotatorAId().toString(), flow.world().annotatorBId().toString());
            if (flow == replaced) {
                assertThat(comparison.get("currentRound")).isNull();
            } else {
                assertThat(String.valueOf(comparison.get("currentRound")))
                        .contains("EXITED", flow.snapshotA(), flow.snapshotB(), "valid=true");
                var frozenPage = api().get(adjudicator, "/api/v1/tasks?stage=ADJUDICATION", Map.class).getBody();
                assertThat(frozenPage).containsEntry("total", 1);
                var item = (Map<?, ?>) ((List<?>) frozenPage.get("items")).getFirst();
                assertThat(item.get("id")).isEqualTo(flow.taskId().toString());
                assertThat(item.get("comparisonRoundState")).isEqualTo("FROZEN");
                String id = finish(adjudicator, flow);
                assertThat(id).isNotBlank();
                withdraw(adjudicator, flow, flow.snapshotB());
                assertThat(adjudicationDraft(adjudicator, flow.taskId()).get("roundBlocked")).isEqualTo(true);
                assertThat(api().get(adjudicator, path + "/results/" + id, Map.class).getBody().get("valid")).isEqualTo(false);
                var compare = api().post(adjudicator, path + "/comparisons", Map.of(), Map.class);
                assertThat(compare.getStatusCode().value()).isEqualTo(409);
                assertThat(compare.getBody().get("code")).isEqualTo("COMPARISON_SOURCE_INVALID");
                assertThat(api().get(adjudicator, path, Map.class).getBody())
                        .containsEntry("comparisonRoundState", "BLOCKED").containsEntry("finalExists", false);
            }
        }
    }

    @Test
    void switchingRoundStartsEmptyKeepsOnlyExplicitlyCopiedBaseTreeAndRejectsOldDecisions() {
        var flow = prepareFlow("keep-round", "SF", "SF");
        var adjudicator = login(flow.world().adjudicatorLogin());
        String baseId = finish(adjudicator, flow);
        String path = "/api/v1/tasks/" + flow.taskId();
        var recordedExport = api().post(adjudicator, path + "/exports", Map.of(
                "snapshotId", baseId, "format", "JSON"), Map.class);
        assertThat(recordedExport.getStatusCode().value()).isEqualTo(201);
        String oldFile = "/api/v1/files/" + recordedExport.getBody().get("fileId") + "/download";
        assertThat(api().get(adjudicator, oldFile, String.class).getStatusCode().value()).isEqualTo(200);
        String freshA = submitAnnotation(flow.world().annotatorALogin(), 1, flow);
        var frozen = freeze(adjudicator, flow.taskId(), List.of(freshA, flow.snapshotB()));
        assertThat(frozen.getStatusCode().value()).as(String.valueOf(frozen.getBody())).isEqualTo(200);
        assertThat(frozen.getBody().get("baseFinalSnapshotId")).isEqualTo(baseId);

        var draft = adjudicationDraft(adjudicator, flow.taskId());
        assertThat(draft.get("roots")).isEqualTo(List.of());
        assertThat(draft.get("elements")).isEqualTo(List.of());
        assertThat(draft.get("graphConfirmed")).isEqualTo(false);
        assertThat(draft.get("decisions")).isEqualTo(List.of());
        assertThat((List<?>) draft.get("historyDecisions")).hasSize(5);
        var sourceBefore = decide(adjudicator, flow.taskId(), Map.of("targetKind", "ELEMENT", "action", "ADOPT",
                "sourceSnapshotId", flow.snapshotA(), "sourceItemId", flow.segmentIds().getFirst(), "reason", "旧来源"));
        assertThat(sourceBefore.getStatusCode().value()).isEqualTo(409);

        Map<?, ?> baseRoot = (Map<?, ?>) ((List<?>) draft.get("baseFinalRoots")).getFirst();
        for (String segmentId : flow.segmentIds()) {
            adoptElement(adjudicator, flow.taskId(), freshA, segmentId, "新轮采纳");
        }
        var unresolved = confirmGraph(adjudicator, flow);
        var refused = finalizeTask(adjudicator, flow.taskId(), revision(unresolved), true);
        assertThat(refused.getStatusCode().value()).isEqualTo(409);
        assertThat(refused.getBody().get("code")).isEqualTo("UNRESOLVED_RELATION_DISPUTES");

        var kept = decide(adjudicator, flow.taskId(), Map.of("targetKind", "RELATION", "action", "KEEP_CURRENT",
                "sourceSnapshotId", baseId, "sourceItemId", baseRoot.get("rootNodeId"),
                "targetKey", baseRoot.get("targetKey"), "reason", "保留基准最终版的完整关系"));
        assertThat(kept.getStatusCode().value()).as(String.valueOf(kept.getBody())).isEqualTo(200);
        assertThat((List<?>) kept.getBody().get("roots")).hasSize(1);
        assertThat(String.valueOf(kept.getBody().get("relationTargets"))).contains("KEPT");
        var result = finalizeTask(adjudicator, flow.taskId(), revision(confirmGraph(adjudicator, flow)), true);
        assertThat(result.getStatusCode().value()).as(String.valueOf(result.getBody())).isEqualTo(200);

        // The replaced A snapshot is absent from the new round, but the KEEP_CURRENT
        // decision still explicitly depends on the old final's frozen evidence.
        withdraw(adjudicator, flow, flow.snapshotA());
        assertThat(api().get(adjudicator, oldFile, String.class).getStatusCode().value()).isEqualTo(409);
        assertThat(api().get(adjudicator, path, Map.class).getBody()).containsEntry("comparisonRoundState", "BLOCKED");
        assertThat(adjudicationDraft(adjudicator, flow.taskId()).get("roundBlocked")).isEqualTo(true);
        assertThat(api().get(adjudicator, path + "/results/" + result.getBody().get("finalSnapshotId"), Map.class)
                .getBody().get("valid")).isEqualTo(false);
    }

    @Test
    void withdrawnSubmissionDoesNotCountAsCurrentProgress() {
        Flow flow = prepareUnfrozenFlow("withdraw-progress", "SF", "SF");
        var adjudicator = login(flow.world().adjudicatorLogin());
        String path = "/api/v1/tasks/" + flow.taskId();
        assertThat(api().get(adjudicator, path, Map.class).getBody().get("submittedCount")).isEqualTo(2);
        withdraw(adjudicator, flow, flow.snapshotA());
        assertThat(api().get(adjudicator, path, Map.class).getBody().get("submittedCount")).isEqualTo(1);
        var a = login(flow.world().annotatorALogin());
        var b = login(flow.world().annotatorBLogin());
        for (var actor : List.of(adjudicator, a)) {
            assertThat(api().get(actor, "/api/v1/tasks?stage=ADJUDICATION", Map.class).getBody()).containsEntry("total", 0);
            assertThat(api().get(actor, "/api/v1/tasks?stage=ANNOTATION", Map.class).getBody()).containsEntry("total", 1);
        }
        var page = api().get(b, "/api/v1/tasks?stage=ADJUDICATION", Map.class).getBody();
        assertThat(page).containsEntry("total", 1);
        var own = (Map<?, ?>) ((List<?>) page.get("items")).getFirst();
        assertThat(own.get("myDraftSubmitted")).isEqualTo(true);
        assertThat(own.get("myProposalState")).isEqualTo("SUBMITTED");
        assertThat(api().get(a, path, Map.class).getBody()).containsEntry("myDraftSubmitted", false);
        assertThat(api().get(adjudicator, path, Map.class).getBody()).containsEntry("comparisonRoundState", "NONE")
                .doesNotContainKeys("myDraftSubmitted", "myProposalState");
        assertThat(api().get(login(flow.world().annotatorALogin()), path + "/drafts/me", Map.class)
                .getBody().get("submitted")).isEqualTo(false);
    }

    @Test
    void separatelyAdoptedRootsKeepTheirSharedSubtreeInOneSnapshot() {
        Flow flow = prepareUnfrozenFlow("shared-adoption", "SF", "SF");
        var adjudicator = login(flow.world().adjudicatorLogin());
        String owner = flow.world().annotatorALogin();
        String support = flow.relationNodeA();
        String attack = UUID.randomUUID().toString();
        var segmentIds = flow.segmentIds();
        List<Map<String, Object>> elements = segmentIds.stream()
                .map(id -> Map.<String, Object>of("segmentId", id, "labelCode", "SF")).toList();
        var nodes = List.of(
                relation(support, "S", List.of(argSegment(segmentIds.get(0)), argSegment(segmentIds.get(1)))),
                relation(attack, "A", List.of(argSegment(segmentIds.get(2)), Map.of("relationId", support))));
        var saved = saveDraft(owner, flow.taskId(), elements, nodes, List.of(support, attack), 1L);
        assertThat(saved.getStatusCode().value()).as(String.valueOf(saved.getBody())).isEqualTo(200);
        String nestedSource = submitAnnotation(owner, revision(saved.getBody()), flow);
        var frozen = freeze(adjudicator, flow.taskId(), List.of(nestedSource, flow.snapshotB()));
        assertThat(frozen.getStatusCode().value()).as(String.valueOf(frozen.getBody())).isEqualTo(200);
        for (String segment : segmentIds) {
            adoptElement(adjudicator, flow.taskId(), nestedSource, segment, "采纳原提交要素");
        }
        for (String root : List.of(support, attack)) {
            var adopted = decide(adjudicator, flow.taskId(), Map.of("targetKind", "RELATION", "action", "ADOPT",
                    "sourceSnapshotId", nestedSource, "sourceItemId", root, "reason", "保留原提交的共享结构"));
            assertThat(adopted.getStatusCode().value()).as(String.valueOf(adopted.getBody())).isEqualTo(200);
        }

        var draft = confirmGraph(adjudicator, flow);
        var roots = (List<?>) draft.get("roots");
        assertThat(roots).hasSize(2);
        assertThat((List<?>) draft.get("relationNodes")).hasSize(2);
        var finalization = finalizeTask(adjudicator, flow.taskId(), revision(draft), true);
        assertThat(finalization.getStatusCode().value()).as(String.valueOf(finalization.getBody())).isEqualTo(200);
        UUID finalId = UUID.fromString(finalization.getBody().get("finalSnapshotId").toString());
        Integer finalNodes = jdbc.queryForObject("select count(*) from relation_expr where snapshot_id=?", Integer.class, finalId);
        assertThat(finalNodes).isEqualTo(2);
        String shared = jdbc.queryForObject("""
                select child_node_id::text from relation_argument
                where snapshot_id=? and child_node_id is not null
                """, String.class, finalId);
        assertThat(shared).isEqualTo(roots.getFirst());
    }

    @Test
    void reviewIssuesArePrivateAndBecomeReadOnlyAfterReplacingTheirSegmentation() {
        Flow flow = prepareFlow("historical-review", "SF", "SF");
        var adjudicator = login(flow.world().adjudicatorLogin());
        var annotator = login(flow.world().annotatorALogin());
        String path = "/api/v1/tasks/" + flow.taskId() + "/review-issues";
        var question = Map.of(
                "segVersionId", flow.segVersionId(), "objectRef", Map.of("segmentId", flow.segmentIds().getFirst()),
                "question", "本切割上的争议");
        var missingKey = api().post(adjudicator, path, question, Map.class);
        assertThat(missingKey.getStatusCode().value()).isEqualTo(428);
        assertThat(missingKey.getBody().get("code")).isEqualTo("MISSING_OPERATION_ID");
        UUID operation = UUID.randomUUID();
        var created = api().postWrite(adjudicator, path, question, null, operation, Map.class);
        var replayed = api().postWrite(adjudicator, path, question, null, operation, Map.class);
        assertThat(created.getStatusCode().value()).as(String.valueOf(created.getBody())).isEqualTo(200);
        assertThat(replayed.getBody()).isEqualTo(created.getBody());
        assertThat(created.getBody()).containsEntry("segVersionId", flow.segVersionId().toString())
                .containsEntry("historical", false);
        assertThat(api().get(annotator, path, String.class).getStatusCode().value()).isEqualTo(403);
        assertThat(api().get(adjudicator, path + "?state=INVALID", Map.class).getStatusCode().value()).isEqualTo(422);

        var proposals = List.of(flow.proposalA(), flow.proposalB());
        var metric = recordMetric(adjudicator, flow.taskId(), flow.definitionId(), proposals);
        assertThat(metric.getStatusCode().value()).as(String.valueOf(metric.getBody())).isEqualTo(200);
        UUID metricId = UUID.fromString(metric.getBody().get("id").toString());
        var replacement = confirmUnified(adjudicator, flow.taskId(), proposals, spans(20, 40, 60), metricId);
        assertThat(replacement.getStatusCode().value()).as(String.valueOf(replacement.getBody())).isEqualTo(200);
        var opinion = api().postWrite(adjudicator, "/api/v1/review-issues/" + created.getBody().get("id") + "/opinion",
                Map.of("opinion", "旧切割不能更新", "confirmedPerson", "专家", "evidence", "合成测试"), 0L, Map.class);
        assertThat(opinion.getStatusCode().value()).isEqualTo(409);
        assertThat(opinion.getBody().get("code")).isEqualTo("STALE_SEGMENTATION");
        var page = api().get(adjudicator, path + "?state=PENDING&pageSize=1&segVersionId=" + flow.segVersionId(), Map.class);
        assertThat(page.getStatusCode().value()).isEqualTo(200);
        assertThat(page.getBody().get("total")).isEqualTo(1);
        var old = (Map<?, ?>) ((List<?>) page.getBody().get("items")).getFirst();
        assertThat(old.get("historical")).isEqualTo(true);
        assertThat(old.get("state")).isEqualTo("PENDING");
        assertThat(((Number) adjudicationDraft(adjudicator, flow.taskId()).get("pendingReviews")).intValue()).isZero();
    }

    @Test
    void distinctAuthorsSaveWhileTaskHasSharedLockButSegmentationNeedsExclusiveLock() throws Exception {
        Flow flow = prepareFlow("shared-task-lock", "SF", "SF");
        var adjudicator = login(flow.world().adjudicatorLogin());
        var metric = recordMetric(adjudicator, flow.taskId(), flow.definitionId(), List.of(flow.proposalA(), flow.proposalB()));
        UUID metricId = UUID.fromString(metric.getBody().get("id").toString());
        try (var connection = jdbc.getDataSource().getConnection(); var pool = Executors.newFixedThreadPool(3)) {
            connection.setAutoCommit(false);
            try (var lock = connection.prepareStatement("select id from annotation_task where id=? for share")) {
                lock.setObject(1, flow.taskId());
                lock.executeQuery().close();
            }
            var a = pool.submit(() -> saveDraft(flow.world().annotatorALogin(), flow.taskId(), List.of(), List.of(), List.of(), 1));
            var b = pool.submit(() -> saveDraft(flow.world().annotatorBLogin(), flow.taskId(), List.of(), List.of(), List.of(), 1));
            try {
                assertThat(a.get(10, TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(200);
                assertThat(b.get(10, TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(200);
                var attempted = pool.submit(() -> confirmUnified(adjudicator, flow.taskId(),
                        List.of(flow.proposalA(), flow.proposalB()), spans(20, 40, 60), metricId));
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> attempted.get(500, TimeUnit.MILLISECONDS))
                        .isInstanceOf(java.util.concurrent.TimeoutException.class);
                connection.commit();
                assertThat(attempted.get(10, TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(200);
            } finally {
                connection.rollback();
            }
        }
    }

    private void withdraw(com.nju.lawarg.support.TestApi.Session adjudicator, Flow flow, String id) {
        String taskPath = "/api/v1/tasks/" + flow.taskId();
        long taskRevision = revision(api().get(adjudicator, taskPath, Map.class).getBody());
        var reply = api().postWrite(adjudicator, taskPath + "/snapshots/" + id + "/withdrawal",
                Map.of("reason", "有记录的来源失效"), taskRevision, Map.class);
        assertThat(reply.getStatusCode().value()).isEqualTo(204);
    }

    private String finish(com.nju.lawarg.support.TestApi.Session adjudicator, Flow flow) {
        for (String segmentId : flow.segmentIds()) {
            adoptElement(adjudicator, flow.taskId(), flow.snapshotA(), segmentId, "采纳本轮冻结证据");
        }
        var root = decide(adjudicator, flow.taskId(), Map.of("targetKind", "RELATION", "action", "ADOPT",
                "sourceSnapshotId", flow.snapshotA(), "sourceItemId", flow.relationNodeA(), "reason", "采纳根树"));
        assertThat(root.getStatusCode().value()).as(String.valueOf(root.getBody())).isEqualTo(200);
        var finalization = finalizeTask(adjudicator, flow.taskId(), revision(confirmGraph(adjudicator, flow)), true);
        assertThat(finalization.getStatusCode().value()).as(String.valueOf(finalization.getBody())).isEqualTo(200);
        return String.valueOf(finalization.getBody().get("finalSnapshotId"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> confirmGraph(com.nju.lawarg.support.TestApi.Session actor, Flow flow) {
        var graph = reviewGraph(actor, flow.taskId(), flow.segVersionId(),
                "复核论证图", revision(adjudicationDraft(actor, flow.taskId())));
        assertThat(graph.getStatusCode().value()).as(String.valueOf(graph.getBody())).isEqualTo(200);
        return graph.getBody();
    }

    private String submitAnnotation(String login, long revision, Flow flow) {
        var saved = submitAnnotation(login, flow.taskId(), revision, flow.segVersionId());
        assertThat(saved.getStatusCode().value()).as(String.valueOf(saved.getBody())).isEqualTo(200);
        return String.valueOf(saved.getBody().get("snapshotId"));
    }
}
