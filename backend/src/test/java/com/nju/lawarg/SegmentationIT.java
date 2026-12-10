package com.nju.lawarg;

import com.nju.lawarg.support.AbstractFlowIT;
import com.nju.lawarg.support.TestApi;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SegmentationIT extends AbstractFlowIT {

    private record Prepared(World world, UUID taskId, UUID definitionId, TestApi.Session adjudicator,
                            String proposalA, String proposalB) {
    }

    /** 建立任务、提交两份提案并登记一致性指标。 */
    private Prepared prepare(String prefix, List<Map<String, Object>> spansA,
                             List<Map<String, Object>> spansB, boolean confirmDefinition) {
        World world = worldWithText(prefix, "甲".repeat(100));
        Map<String, Object> task = createFormalTask(world, prefix + " 任务");
        UUID taskId = UUID.fromString(task.get("id").toString());
        saveProposal(world.annotatorALogin(), taskId, spansA, 0);
        String proposalA = saveProposal(world.annotatorALogin(), taskId, spansA, 1)
                .get("segVersionId").toString();
        saveProposal(world.annotatorBLogin(), taskId, spansB, 0);
        String proposalB = saveProposal(world.annotatorBLogin(), taskId, spansB, 1)
                .get("segVersionId").toString();

        TestApi.Session annA = login(world.annotatorALogin());
        long revA = ((Number) getProposal(world.annotatorALogin(), taskId).get("revision")).longValue();
        assertThat(submitProposal(world.annotatorALogin(), taskId, revA).getStatusCode().value()).isEqualTo(200);
        long revB = ((Number) getProposal(world.annotatorBLogin(), taskId).get("revision")).longValue();
        assertThat(submitProposal(world.annotatorBLogin(), taskId, revB).getStatusCode().value()).isEqualTo(200);

        UUID definitionId = newMetricDefinition();
        if (confirmDefinition) {
            String adminLogin = uniqueLogin(prefix + "-admin");
            UUID adminId = fixtures.user(adminLogin, "ADMIN");
            confirmMetricDefinition(adminId, definitionId);
        }
        return new Prepared(world, taskId, definitionId, login(world.adjudicatorLogin()), proposalA, proposalB);
    }

    @Test
    void comparisonRequiresBothCurrentAdjudicatorRoleAndAssignment() {
        World world = world("seg-access");
        UUID id = UUID.fromString(createFormalTask(world, "切割对照权限").get("id").toString());
        String path = "/api/v1/tasks/" + id + "/segmentation-comparison";
        String outsider = uniqueLogin("outside-adj");
        fixtures.user(outsider, "ADJUDICATOR");
        for (String actor : List.of(outsider, world.creatorLogin(), world.annotatorALogin())) {
            var denied = api().get(login(actor), path, Map.class);
            assertThat(denied.getStatusCode().value()).isEqualTo(403);
            assertThat(denied.getBody()).doesNotContainKeys("reasonText", "proposals");
        }
        assertThat(api().get(null, path, Map.class).getStatusCode().value()).isEqualTo(401);
    }

    @Test
    @SuppressWarnings("unchecked")
    void comparisonReadsFrozenRangeAndOnlySubmittedProposalVersions() {
        String reason = "𠀀甲，😀乙。";
        World world = worldWithText("seg-src", "头" + reason + "尾");
        UUID revision = jdbc.queryForObject("select document_revision_id from reason_scope where id=?",
                UUID.class, world.scopeId());
        UUID scope = UUID.randomUUID();
        jdbc.update("insert into reason_scope(id, document_revision_id, start_cp, end_cp, confirmed_by, scope_hash) "
                        + "values (?, ?, 1, 7, ?, ?)", scope, revision, world.creatorId(),
                com.nju.lawarg.common.Hashes.sha256(reason));
        var task = api().post(login(world.creatorLogin()), "/api/v1/tasks", Map.of(
                "name", "切割对照版本", "kind", "FORMAL", "scopeId", scope, "guideVersionId", world.guideId(),
                "annotatorIds", List.of(world.annotatorAId(), world.annotatorBId()),
                "adjudicatorId", world.adjudicatorId()), Map.class);
        assertThat(task.getStatusCode().value()).isEqualTo(201);
        UUID id = UUID.fromString(task.getBody().get("id").toString());
        String path = "/api/v1/tasks/" + id;
        Map<String, Object> a = saveProposal(world.annotatorALogin(), id, spans(3, 6), 0);
        Map<String, Object> b = saveProposal(world.annotatorBLogin(), id, spans(3, 6), 0);
        assertThat(submitProposal(world.annotatorALogin(), id, 1).getStatusCode().value()).isEqualTo(200);
        TestApi.Session reader = login(world.adjudicatorLogin());
        var response = api().get(reader, path + "/segmentation-comparison", Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        var body = (Map<String, Object>) response.getBody();
        assertThat(body).containsEntry("taskId", id.toString()).containsEntry("reasonText", reason)
                .containsEntry("scopeId", scope.toString()).containsEntry("documentRevisionId", revision.toString())
                .containsEntry("scopeStartCp", 1).containsEntry("scopeEndCp", 7)
                .containsEntry("guideVersionId", world.guideId().toString());
        var proposals = (List<Map<String, Object>>) body.get("proposals");
        assertThat(proposals).singleElement().satisfies(source -> assertThat(source)
                .containsEntry("segVersionId", a.get("segVersionId")).containsEntry("ownerId", world.annotatorAId().toString())
                .containsEntry("revision", 2).containsEntry("boundaryEnds", List.of(3, 6)));
        assertThat(api().get(reader, path + "/segmentation-proposals", List.class).getBody()).hasSize(1);
        assertThat(api().get(reader, path + "/segmentation-proposals/me", Map.class).getStatusCode().value()).isEqualTo(403);
        assertThat(api().get(login(world.annotatorALogin()), path + "/segmentation-proposals", Map.class)
                .getStatusCode().value()).isEqualTo(403);

        assertThat(submitProposal(world.annotatorBLogin(), id, 1).getStatusCode().value()).isEqualTo(200);
        List<String> sources = List.of(a.get("segVersionId").toString(), b.get("segVersionId").toString());
        UUID definition = newMetricDefinition();
        confirmMetricDefinition(fixtures.user(uniqueLogin("seg-admin"), "ADMIN"), definition);
        var metric = recordMetric(reader, id, definition, sources);
        assertThat(metric.getStatusCode().value()).isEqualTo(200);
        var confirmed = confirmUnified(reader, id, sources, spans(1, 3, 4, 6),
                UUID.fromString(metric.getBody().get("id").toString()));
        assertThat(confirmed.getStatusCode().value()).isEqualTo(200);
        List<Map<String, Object>> segments = api().get(reader, path + "/unified-segments", List.class).getBody();
        assertThat(segments).extracting(segment -> segment.get("quote")).containsExactly("𠀀", "甲，", "😀", "乙。");
        assertThat(jdbc.queryForList("select proposal_id::text from segmentation_source where unified_id=?",
                String.class, UUID.fromString(confirmed.getBody().get("unifiedId").toString())))
                .containsExactlyInAnyOrderElementsOf(sources);
        var reloaded = api().get(reader, path + "/segmentation-comparison", Map.class).getBody();
        var bound = (Map<String, Object>) reloaded.get("confirmed");
        assertThat(bound).containsEntry("segVersionId", confirmed.getBody().get("unifiedId"))
                .containsEntry("boundaryEnds", List.of(1, 3, 4, 6));
        assertThat((List<String>) bound.get("proposalIds")).containsExactlyInAnyOrderElementsOf(sources);
    }

    @Test
    void consistencyExactlyEightyPercentIsRejected() {
        // A 的边界 {0,25,50,100}；B 的边界 {0,25,50,75,100} → |交|=4 |并|=5 = 0.8
        Prepared p = prepare("thr80",
                spans(25, 50, 100), spans(25, 50, 75, 100), true);
        ResponseEntity<Map> metric = recordMetric(p.adjudicator(), p.taskId(), p.definitionId(),
                List.of(p.proposalA(), p.proposalB()));
        assertThat(metric.getStatusCode().value()).as(String.valueOf(metric.getBody())).isEqualTo(200);
        assertThat(String.valueOf(metric.getBody().get("value"))).isEqualTo("0.800000");

        ResponseEntity<Map> unified = confirmUnified(p.adjudicator(), p.taskId(),
                List.of(p.proposalA(), p.proposalB()), spans(25, 50, 75, 100),
                UUID.fromString(metric.getBody().get("id").toString()));
        assertThat(unified.getStatusCode().value()).isEqualTo(409);
        assertThat(unified.getBody().get("code")).isEqualTo("BELOW_THRESHOLD");
    }

    @Test
    void consistencyAboveEightyPercentAllowsUnifiedSegmentation() {
        // A {0,20,40,60,100}；B {0,20,40,60,80,100} → 5/6 ≈ 0.8333 > 0.8
        Prepared p = prepare("thr83",
                spans(20, 40, 60, 100), spans(20, 40, 60, 80, 100), true);
        ResponseEntity<Map> metric = recordMetric(p.adjudicator(), p.taskId(), p.definitionId(),
                List.of(p.proposalA(), p.proposalB()));
        assertThat(metric.getStatusCode().value()).as(String.valueOf(metric.getBody())).isEqualTo(200);

        ResponseEntity<Map> unified = confirmUnified(p.adjudicator(), p.taskId(),
                List.of(p.proposalA(), p.proposalB()), spans(20, 40, 60, 80, 100),
                UUID.fromString(metric.getBody().get("id").toString()));
        assertThat(unified.getStatusCode().value()).as(String.valueOf(unified.getBody())).isEqualTo(200);
        assertThat((Integer) unified.getBody().get("segmentCount")).isEqualTo(5);

        Map<?, ?> task = api().get(p.adjudicator(), "/api/v1/tasks/" + p.taskId(), Map.class).getBody();
        assertThat(task.get("unifiedConfirmed")).isEqualTo(true);
    }

    @Test
    void metricDefinitionMustBeConfirmedBeforeFormalUse() {
        Prepared p = prepare("metric", spans(50, 100), spans(50, 100), false);
        ResponseEntity<Map> metric = recordMetric(p.adjudicator(), p.taskId(), p.definitionId(),
                List.of(p.proposalA(), p.proposalB()));
        assertThat(metric.getStatusCode().value()).isEqualTo(409);
        assertThat(metric.getBody().get("code")).isEqualTo("METRIC_NOT_READY");
    }

    @Test
    void unifiedRequiresTwoIndependentSubmittedProposals() {
        World world = worldWithText("indep", "乙".repeat(100));
        Map<String, Object> task = createFormalTask(world, "独立性任务");
        UUID taskId = UUID.fromString(task.get("id").toString());
        String proposalA = saveProposal(world.annotatorALogin(), taskId, spans(50, 100), 0)
                .get("segVersionId").toString();
        long rev = ((Number) getProposal(world.annotatorALogin(), taskId).get("revision")).longValue();
        submitProposal(world.annotatorALogin(), taskId, rev);

        UUID definitionId = newMetricDefinition();
        UUID adminId = fixtures.user(uniqueLogin("indep-admin"), "ADMIN");
        confirmMetricDefinition(adminId, definitionId);
        TestApi.Session adjudicator = login(world.adjudicatorLogin());

        ResponseEntity<Map> metric = recordMetric(adjudicator, taskId, definitionId, List.of(proposalA));
        assertThat(metric.getStatusCode().value()).isEqualTo(422);

        ResponseEntity<Map> unified = confirmUnified(adjudicator, taskId, List.of(proposalA),
                spans(50, 100), UUID.randomUUID());
        assertThat(unified.getStatusCode().value()).isEqualTo(409);
    }

    @Test
    void coverageGapIsRejectedBeforeSaving() {
        World world = world("gap");
        Map<String, Object> task = createFormalTask(world, "切割校验");
        UUID taskId = UUID.fromString(task.get("id").toString());
        var session = login(world.annotatorALogin());
        ResponseEntity<Map> response = api().put(session,
                "/api/v1/tasks/" + taskId + "/segmentation-proposals/me",
                Map.of("spans", List.of(
                        Map.of("startCp", 0, "endCp", 10),
                        Map.of("startCp", 12, "endCp", 30))), 0L, Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody().get("code")).isEqualTo("SEGMENTATION_GAP");
    }

    @Test
    void ifMatchIsRequiredAndStaleRevisionIsRejected() {
        World world = world("ifmatch");
        Map<String, Object> task = createFormalTask(world, "If-Match 测试");
        UUID taskId = UUID.fromString(task.get("id").toString());
        var session = login(world.annotatorALogin());
        List<Map<String, Object>> spans = defaultSpans(world.reasonText());

        ResponseEntity<Map> missing = api().put(session,
                "/api/v1/tasks/" + taskId + "/segmentation-proposals/me",
                Map.of("spans", spans), null, Map.class);
        assertThat(missing.getStatusCode().value()).isEqualTo(400);
        assertThat(missing.getBody().get("code")).isEqualTo("MISSING_IF_MATCH");

        saveProposal(world.annotatorALogin(), taskId, spans, 0);
        ResponseEntity<Map> stale = api().put(session,
                "/api/v1/tasks/" + taskId + "/segmentation-proposals/me",
                Map.of("spans", spans), 0L, Map.class);
        assertThat(stale.getStatusCode().value()).isEqualTo(409);
        assertThat(stale.getBody().get("code")).isEqualTo("STALE_REVISION");
        assertThat(stale.getBody().get("latestRevision")).isEqualTo(1);
    }

    @Test
    void replacingUnifiedSegmentationMarksDownstreamDraftsStaleWithoutDeleting() {
        Prepared p = prepare("replace", spans(50, 100), spans(50, 100), true);
        ResponseEntity<Map> metric = recordMetric(p.adjudicator(), p.taskId(), p.definitionId(),
                List.of(p.proposalA(), p.proposalB()));
        ResponseEntity<Map> first = confirmUnified(p.adjudicator(), p.taskId(),
                List.of(p.proposalA(), p.proposalB()), spans(50, 100),
                UUID.fromString(metric.getBody().get("id").toString()));
        assertThat(first.getStatusCode().value()).isEqualTo(200);
        String firstUnified = first.getBody().get("unifiedId").toString();

        Map<String, Object> initial = getDraft(p.world().annotatorALogin(), p.taskId());
        assertThat(initial.get("segVersionId")).isEqualTo(firstUnified);
        List<Map<String, Object>> segments = (List<Map<String, Object>>) initial.get("segments");
        List<Map<String, Object>> elements = new java.util.ArrayList<>();
        for (var segment : segments) {
            elements.add(Map.of("segmentId", segment.get("segmentId"), "labelCode", "SF"));
        }
        var save = saveDraft(p.world().annotatorALogin(), p.taskId(), elements, List.of(), List.of(), 0);
        assertThat(save.getStatusCode().value()).as(String.valueOf(save.getBody())).isEqualTo(200);
        assertThat(((Number) save.getBody().get("revision")).longValue()).isEqualTo(1);

        // 以相同提案重新确认一个新统一版，旧草稿必须保留但标记为历史失效
        ResponseEntity<Map> second = confirmUnified(p.adjudicator(), p.taskId(),
                List.of(p.proposalA(), p.proposalB()), spans(50, 100),
                UUID.fromString(metric.getBody().get("id").toString()));
        assertThat(second.getStatusCode().value()).isEqualTo(200);
        assertThat(second.getBody().get("unifiedId")).isNotEqualTo(firstUnified);

        Map<String, Object> after = getDraft(p.world().annotatorALogin(), p.taskId());
        assertThat(after.get("validity")).isEqualTo("STALE");
        assertThat(after.get("staleSegmentation")).isEqualTo(true);
        assertThat(((Number) after.get("revision")).longValue()).isEqualTo(1);
        Integer drafts = jdbc.queryForObject("select count(*) from annotation_draft where id is not null",
                Integer.class);
        assertThat(drafts).isNotNull();
        Integer events = jdbc.queryForObject("select count(*) from version_validity "
                + "where object_kind = 'ANNOTATION_DRAFT' and state = 'STALE'", Integer.class);
        assertThat(events).isNotNull().isGreaterThan(0);
    }
}
