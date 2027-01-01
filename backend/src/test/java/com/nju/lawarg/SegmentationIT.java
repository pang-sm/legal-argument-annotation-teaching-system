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
        assertThat((List<?>) api().get(reader, path + "/segmentation-proposals", Map.class)
                .getBody().get("items")).hasSize(1);
        assertThat(api().get(reader, path + "/segmentation-proposals/me", Map.class).getStatusCode().value()).isEqualTo(403);
        var personal = api().get(login(world.annotatorALogin()), path + "/segmentation-proposals", Map.class);
        assertThat(personal.getStatusCode().value()).isEqualTo(200);
        assertThat((List<?>) personal.getBody().get("items")).hasSize(1);
        assertThat(((Map<?, ?>) ((List<?>) personal.getBody().get("items")).getFirst()).get("ownerId"))
                .isEqualTo(world.annotatorAId().toString());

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
    void formalMetricRejectsRepeatedProposalAndKeepsExactEvidence() {
        Prepared p = prepare("metric-evidence", spans(25, 50, 100), spans(25, 50, 75, 100), true);
        var repeated = recordMetric(p.adjudicator(), p.taskId(), p.definitionId(),
                List.of(p.proposalA(), p.proposalB(), p.proposalA()));
        assertThat(repeated.getStatusCode().value()).isEqualTo(422);
        assertThat(repeated.getBody()).containsEntry("code", "DUPLICATE_OWNER_PROPOSAL");

        var metric = recordMetric(p.adjudicator(), p.taskId(), p.definitionId(),
                List.of(p.proposalA(), p.proposalB()));
        assertThat(metric.getStatusCode().value()).isEqualTo(200);
        assertThat(metric.getBody()).containsEntry("minimumValue", "0.800000")
                .containsEntry("pairCount", 1).containsEntry("passesFormalGate", false);
        var pair = (Map<?, ?>) ((List<?>) metric.getBody().get("pairs")).getFirst();
        assertThat(pair.get("intersection")).isEqualTo(4);
        assertThat(pair.get("union")).isEqualTo(5);
        assertThat(pair.get("leftProposalId")).isEqualTo(p.proposalA());
        assertThat(pair.get("rightProposalId")).isEqualTo(p.proposalB());
        assertThat(api().get(login(p.world().annotatorALogin()), "/api/v1/tasks/" + p.taskId() + "/metrics", String.class)
                .getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void missingWrittenApprovalCannotConfirmAndSameVersionCannotRewriteIt() {
        UUID definition = newMetricDefinition();
        var admin = loginForMetricAdmin("approval");
        String path = "/api/v1/admin/metric-definitions/" + definition + "/confirm";
        var empty = api().post(admin, path, Map.of(), Map.class);
        assertThat(empty.getStatusCode().value()).isEqualTo(422);
        assertThat(empty.getBody()).containsEntry("code", "MISSING_METRIC_APPROVAL");

        Map<String, Object> first = Map.of("approvalEvidence", "隔离测试批准依据", "approvedBy", "测试负责人",
                "approvedOn", "2020-01-01");
        var accepted = api().post(admin, path, first, Map.class);
        assertThat(accepted.getStatusCode().value()).isEqualTo(200);
        assertThat(accepted.getBody()).containsEntry("approvalEvidence", "隔离测试批准依据")
                .containsEntry("approvedBy", "测试负责人").containsEntry("approvedOn", "2020-01-01");
        var changed = api().post(admin, path, Map.of("approvalEvidence", "改写依据", "approvedBy", "另一个人",
                "approvedOn", "2020-01-02"), Map.class);
        assertThat(changed.getStatusCode().value()).isEqualTo(409);
        assertThat(changed.getBody()).containsEntry("code", "METRIC_APPROVAL_FROZEN");
    }

    @Test
    void threeIndependentProposalsAreRecordedButCannotConfirmFormalUntilPolicyIsApproved() {
        World world = worldWithText("metric-three", "甲".repeat(100));
        String third = uniqueLogin("third-annotator");
        UUID thirdId = fixtures.user(third, "ANNOTATOR");
        var task = api().post(login(world.creatorLogin()), "/api/v1/tasks", Map.of(
                "name", "多人切割候选口径", "kind", "FORMAL", "scopeId", world.scopeId(),
                "guideVersionId", world.guideId(), "adjudicatorId", world.adjudicatorId(),
                "annotatorIds", List.of(world.annotatorAId(), world.annotatorBId(), thirdId)), Map.class);
        assertThat(task.getStatusCode().value()).isEqualTo(201);
        UUID id = UUID.fromString(task.getBody().get("id").toString());
        var versions = new java.util.ArrayList<String>();
        for (String name : List.of(world.annotatorALogin(), world.annotatorBLogin(), third)) {
            versions.add(saveProposal(name, id, spans(50, 100), 0).get("segVersionId").toString());
            assertThat(submitProposal(name, id, 1).getStatusCode().value()).isEqualTo(200);
        }
        UUID definition = newMetricDefinition();
        confirmMetricDefinition(fixtures.user(uniqueLogin("multi-admin"), "ADMIN"), definition);
        var adjudicator = login(world.adjudicatorLogin());
        var metric = recordMetric(adjudicator, id, definition, versions);
        assertThat(metric.getStatusCode().value()).isEqualTo(200);
        assertThat(metric.getBody()).containsEntry("value", "1.000000").containsEntry("minimumValue", "1.000000")
                .containsEntry("pairCount", 3).containsEntry("passesFormalGate", false);
        var result = confirmUnified(adjudicator, id, versions, spans(50, 100),
                UUID.fromString(metric.getBody().get("id").toString()));
        assertThat(result.getStatusCode().value()).isEqualTo(409);
        assertThat(result.getBody()).containsEntry("code", "MULTI_PERSON_POLICY_PENDING");
        var mismatched = confirmUnified(adjudicator, id, versions.subList(0, 2), spans(50, 100),
                UUID.fromString(metric.getBody().get("id").toString()));
        assertThat(mismatched.getStatusCode().value()).isEqualTo(409);
        assertThat(mismatched.getBody()).containsEntry("code", "STALE_INPUT");
    }

    @Test
    @SuppressWarnings("unchecked")
    void migrationAdviceUsesSameTaskVersionIntervalsAndDoesNotMutateDrafts() {
        String text = "甲😀𠀀乙丙丁戊己";
        World world = worldWithText("migration-advice", text);
        var created = api().post(login(world.creatorLogin()), "/api/v1/tasks", Map.of(
                "name", "历史切割建议", "kind", "DEMO", "scopeId", world.scopeId(),
                "guideVersionId", world.guideId(), "adjudicatorId", world.adjudicatorId(),
                "annotatorIds", List.of(world.annotatorAId())), Map.class);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        UUID id = UUID.fromString(created.getBody().get("id").toString());
        var adj = login(world.adjudicatorLogin());
        var old = confirmUnified(adj, id, List.of(), spans(2, 5, 8), UUID.randomUUID());
        assertThat(old.getStatusCode().value()).isEqualTo(200);
        String oldId = old.getBody().get("unifiedId").toString();
        var draft = getDraft(world.annotatorALogin(), id);
        assertThat(draft).containsEntry("segVersionId", oldId);
        List<Map<String, Object>> elements = ((List<Map<String, Object>>) draft.get("segments")).stream()
                .map(item -> Map.of("segmentId", item.get("segmentId"), "labelCode", (Object) "SF")).toList();
        assertThat(saveDraft(world.annotatorALogin(), id, elements, List.of(), List.of(), 0)
                .getStatusCode().value()).isEqualTo(200);

        var next = confirmUnified(adj, id, List.of(), spans(2, 3, 6, 8), UUID.randomUUID());
        assertThat(next.getStatusCode().value()).isEqualTo(200);
        String nextId = next.getBody().get("unifiedId").toString();
        String path = "/api/v1/tasks/" + id + "/segmentation-migration-advice?oldSegVersionId="
                + oldId + "&newSegVersionId=";
        var advice = api().get(adj, path + nextId, Map.class);
        assertThat(advice.getStatusCode().value()).isEqualTo(200);
        assertThat(advice.getBody()).containsEntry("requiresAlignment", false).containsEntry("code", "OK");
        List<Map<String, Object>> entries = (List<Map<String, Object>>) advice.getBody().get("entries");
        assertThat(entries.get(0)).containsEntry("flags", List.of("EXACT"));
        assertThat(entries.get(1)).containsEntry("flags", List.of("SPLIT", "MERGE"));
        List<Map<String, Object>> links = (List<Map<String, Object>>) entries.get(1).get("candidates");
        assertThat(links.get(1)).containsEntry("overlapCp", 2);
        assertThat(api().get(login(world.annotatorALogin()), path + nextId, Map.class)
                .getStatusCode().value()).isEqualTo(200);
        String outsider = uniqueLogin("migration-outsider");
        fixtures.user(outsider, "ANNOTATOR");
        assertThat(api().get(login(outsider), path + nextId, Map.class).getStatusCode().value()).isEqualTo(403);
        assertThat(api().get(adj, path + UUID.randomUUID(), Map.class).getStatusCode().value()).isEqualTo(404);
        Map<String, Object> unchangedDraft = getDraft(world.annotatorALogin(), id);
        assertThat(unchangedDraft).containsEntry("segVersionId", oldId).containsEntry("staleSegmentation", true);
        assertThat((List<?>) unchangedDraft.get("elements")).hasSize(3);
    }

    private TestApi.Session loginForMetricAdmin(String prefix) {
        String login = uniqueLogin(prefix);
        fixtures.user(login, "ADMIN");
        return login(login);
    }

    @Test
    @SuppressWarnings("unchecked")
    void proposalPersistsCompleteReversedInputInOriginalUnicodeOrder() {
        var world = worldWithText("source-order", "𠀀😀甲乙");
        UUID task = UUID.fromString(createFormalTask(world, "逆序个人提案").get("id").toString());
        var ordered = spans(1, 2, 4);
        var saved = saveProposal(world.annotatorALogin(), task, ordered.reversed(), 0);

        assertSpansInSourceOrder((List<Map<String, Object>>) saved.get("spans"), List.of("𠀀", "😀", "甲乙"));
        var restored = getProposal(world.annotatorALogin(), task);
        assertSpansInSourceOrder((List<Map<String, Object>>) restored.get("spans"), List.of("𠀀", "😀", "甲乙"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void unifiedVersionPersistsCompleteReversedInputInOriginalOrder() {
        Prepared p = prepare("unified-order", spans(20, 100), spans(20, 100), true);
        List<String> sources = List.of(p.proposalA(), p.proposalB());
        var metric = recordMetric(p.adjudicator(), p.taskId(), p.definitionId(), sources);
        assertThat(metric.getStatusCode().value()).isEqualTo(200);
        var confirmed = confirmUnified(p.adjudicator(), p.taskId(), sources, spans(20, 100).reversed(),
                UUID.fromString(metric.getBody().get("id").toString()));
        assertThat(confirmed.getStatusCode().value()).isEqualTo(200);
        String path = "/api/v1/tasks/" + p.taskId() + "/unified-segments";
        var restored = api().get(p.adjudicator(), path, List.class);
        assertThat(restored.getStatusCode().value()).isEqualTo(200);
        assertSpansInSourceOrder(restored.getBody(), List.of("甲".repeat(20), "甲".repeat(80)));
    }

    private void assertSpansInSourceOrder(List<Map<String, Object>> segments, List<String> quotes) {
        assertThat(segments).extracting(segment -> segment.get("quote")).containsExactlyElementsOf(quotes);
        assertThat(segments).extracting(segment -> ((Number) segment.get("ordinal")).intValue())
                .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, quotes.size()).boxed().toList());
    }

    @Test
    void missingSpanCannotReplaceASavedProposal() {
        World world = worldWithText("missing-span", "甲乙丙丁");
        UUID taskId = UUID.fromString(createFormalTask(world, "检查空片段").get("id").toString());
        var saved = saveProposal(world.annotatorALogin(), taskId, spans(2, 4), 0);
        var result = api().put(login(world.annotatorALogin()),
                "/api/v1/tasks/" + taskId + "/segmentation-proposals/me",
                Map.of("spans", java.util.Arrays.asList(Map.of("startCp", 0, "endCp", 4), null)),
                ((Number) saved.get("revision")).longValue(), Map.class);

        assertThat(result.getStatusCode().value()).isEqualTo(422);
        assertThat(result.getBody().get("code")).isEqualTo("SEGMENTATION_INCOMPLETE");
        var unchanged = getProposal(world.annotatorALogin(), taskId);
        assertThat(unchanged.get("revision")).isEqualTo(saved.get("revision"));
        assertThat(unchanged.get("spans")).isEqualTo(saved.get("spans"));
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
        assertThat(missing.getStatusCode().value()).isEqualTo(428);
        assertThat(missing.getBody().get("code")).isEqualTo("MISSING_IF_MATCH");

        saveProposal(world.annotatorALogin(), taskId, spans, 0);
        ResponseEntity<Map> stale = api().put(session,
                "/api/v1/tasks/" + taskId + "/segmentation-proposals/me",
                Map.of("spans", spans), 0L, Map.class);
        assertThat(stale.getStatusCode().value()).isEqualTo(412);
        assertThat(stale.getBody().get("code")).isEqualTo("STALE_REVISION");
        assertThat(stale.getBody().get("latestRevision")).isEqualTo(1);
    }

    @Test
    void unifiedConfirmationChecksTaskEtagAndReturnsTheCommittedRevision() {
        Prepared p = prepare("unified-etag", spans(50, 100), spans(50, 100), true);
        var proposalIds = List.of(p.proposalA(), p.proposalB());
        var metric = recordMetric(p.adjudicator(), p.taskId(), p.definitionId(), proposalIds);
        assertThat(metric.getStatusCode().value()).isEqualTo(200);
        String path = "/api/v1/tasks/" + p.taskId() + "/unified-segmentations";
        var content = Map.of("proposalIds", proposalIds, "metricId", metric.getBody().get("id"),
                "spans", spans(50, 100), "operationId", UUID.randomUUID());
        Long revision = jdbc.queryForObject("select revision from annotation_task where id=?", Long.class, p.taskId());
        assertThat(versionedPost(p.adjudicator(), path, content, null).getStatusCode().value()).isEqualTo(428);
        var stale = versionedPost(p.adjudicator(), path, content, revision + 1);
        assertThat(stale.getStatusCode().value()).isEqualTo(412);
        assertThat(stale.getBody()).containsEntry("code", "STALE_REVISION");
        var success = versionedPost(p.adjudicator(), path, content, revision);
        assertThat(success.getStatusCode().value()).isEqualTo(200);
        assertThat(success.getHeaders().getETag()).isEqualTo("\"" + (revision + 1) + "\"");
        var replay = versionedPost(p.adjudicator(), path, content, revision);
        assertThat(replay.getBody()).isEqualTo(success.getBody());
        assertThat(replay.getHeaders().getETag()).isEqualTo(success.getHeaders().getETag());
        var changedRevision = versionedPost(p.adjudicator(), path, content, revision + 1);
        assertThat(changedRevision.getStatusCode().value()).isEqualTo(409);
        assertThat(changedRevision.getBody()).containsEntry("code", "IDEMPOTENCY_CONFLICT");

        // The first persisted receipt format had no revision in its successful response.
        record LegacyUnifiedRequest(List<?> proposalIds, List<?> spans, Object metricId, String reason) { }
        var oldRequest = new LegacyUnifiedRequest(proposalIds, List.of(
                new com.nju.lawarg.annotation.application.SegmentationService.SpanInput(0, 50),
                new com.nju.lawarg.annotation.application.SegmentationService.SpanInput(50, 100)),
                metric.getBody().get("id"), null);
        String legacyHash = com.nju.lawarg.common.Hashes.sha256(com.nju.lawarg.common.Json.write(oldRequest));
        jdbc.update("update operation_receipt set request_hash=?, response_body=response_body-'revision' where operation_id=?",
                legacyHash, content.get("operationId"));
        var historicalReplay = versionedPost(p.adjudicator(), path, content, revision);
        assertThat(historicalReplay.getStatusCode().value()).isEqualTo(200);
        assertThat(historicalReplay.getBody()).containsEntry("unifiedId", success.getBody().get("unifiedId"));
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

        // 另一账号用来复现旧客户端重建后留下的状态。
        assertThat(saveDraft(p.world().annotatorBLogin(), p.taskId(), List.of(), List.of(), List.of(), 0)
                .getStatusCode().value()).isEqualTo(200);

        // 相同提案仍可用于新统一版，但必须重新登记，指标需绑定当前切割依据。
        var staleMetric = confirmUnified(p.adjudicator(), p.taskId(),
                List.of(p.proposalA(), p.proposalB()), spans(50, 100),
                UUID.fromString(metric.getBody().get("id").toString()));
        assertThat(staleMetric.getStatusCode().value()).isEqualTo(409);
        assertThat(staleMetric.getBody()).containsEntry("code", "STALE_INPUT");
        var freshMetric = recordMetric(p.adjudicator(), p.taskId(), p.definitionId(), List.of(p.proposalA(), p.proposalB()));
        assertThat(freshMetric.getStatusCode().value()).isEqualTo(200);
        assertThat(freshMetric.getBody()).containsEntry("basisSegVersionId", firstUnified);
        ResponseEntity<Map> second = confirmUnified(p.adjudicator(), p.taskId(),
                List.of(p.proposalA(), p.proposalB()), spans(50, 100),
                UUID.fromString(freshMetric.getBody().get("id").toString()));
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

        // 以当前切割重新开始后，前端会同时检查切割版本和草稿有效性。
        var owner = login(p.world().annotatorALogin());
        var replacement = second.getBody().get("unifiedId");
        var restarted = api().put(owner, "/api/v1/tasks/" + p.taskId() + "/drafts/me",
                Map.of("segVersionId", replacement, "guideVersionId", after.get("guideVersionId"),
                        "elements", List.of(), "relationNodes", List.of(), "roots", List.of()), 1L, Map.class);
        assertThat(restarted.getStatusCode().value()).isEqualTo(200);
        assertThat(restarted.getBody()).containsEntry("segVersionId", replacement)
                .containsEntry("staleSegmentation", false).containsEntry("validity", "VALID")
                .containsEntry("revision", 2).containsEntry("elements", List.of());
        assertThat(getDraft(p.world().annotatorALogin(), p.taskId()).get("validity")).isEqualTo("VALID");
        assertThat(jdbc.queryForList("""
                select v.state from version_validity v join annotation_draft d on d.id = v.object_id
                where v.object_kind = 'ANNOTATION_DRAFT' and d.task_id = ? and d.owner_id = ?
                order by v.event_order
                """, String.class, p.taskId(), p.world().annotatorAId())).containsExactly("STALE", "VALID");

        // 旧版重建只更新草稿，并未追加 VALID。读取可恢复编辑，不能改写历史事件。
        assertThat(jdbc.update("""
                update annotation_draft set seg_version_id = ?, revision = revision + 1
                where task_id = ? and owner_id = ?
                """, UUID.fromString(replacement.toString()), p.taskId(), p.world().annotatorBId())).isEqualTo(1);
        var legacy = getDraft(p.world().annotatorBLogin(), p.taskId());
        assertThat(legacy).containsEntry("staleSegmentation", false).containsEntry("validity", "VALID");
        assertThat(jdbc.queryForList("""
                select v.state from version_validity v join annotation_draft d on d.id = v.object_id
                where v.object_kind = 'ANNOTATION_DRAFT' and d.task_id = ? and d.owner_id = ?
                """, String.class, p.taskId(), p.world().annotatorBId())).containsExactly("STALE");
    }

    @Test
    @SuppressWarnings("unchecked")
    void listedMetricsReflectProposalReturnResubmissionAndAuthorEligibility() {
        Prepared p = prepare("metric-rehydrate", spans(20, 40, 60, 100), spans(20, 40, 60, 80, 100), true);
        var recorded = recordMetric(p.adjudicator(), p.taskId(), p.definitionId(),
                List.of(p.proposalA(), p.proposalB()));
        assertThat(recorded.getStatusCode().value()).isEqualTo(200);
        String metricId = String.valueOf(recorded.getBody().get("id"));

        List<Map<String, Object>> initialList = api().get(p.adjudicator(),
                "/api/v1/tasks/" + p.taskId() + "/metrics", List.class).getBody();
        assertThat(initialList).singleElement().satisfies(item -> assertThat(item)
                .containsEntry("id", metricId)
                .containsEntry("currentContextValid", true)
                .containsEntry("passesFormalGate", true));

        // 退修提案 A 后，原指标记录不再通过当前业务上下文校验
        long revA = ((Number) getProposal(p.world().annotatorALogin(), p.taskId()).get("revision")).longValue();
        var returned = api().postWrite(p.adjudicator(),
                "/api/v1/tasks/" + p.taskId() + "/segmentation-proposals/" + p.proposalA() + "/feedback",
                Map.of("note", "首段需重新核对标点边界"), revA, Map.class);
        assertThat(returned.getStatusCode().value()).isEqualTo(201);

        List<Map<String, Object>> afterReturn = api().get(p.adjudicator(),
                "/api/v1/tasks/" + p.taskId() + "/metrics", List.class).getBody();
        assertThat(afterReturn).singleElement().satisfies(item -> assertThat(item)
                .containsEntry("id", metricId)
                .containsEntry("currentContextValid", false)
                .containsEntry("passesFormalGate", false));

        // 标注员 A 创建新修订并重新提交后，旧指标仍绑定旧提案版本，不可冒充有效指标
        var revised = api().postWrite(login(p.world().annotatorALogin()),
                "/api/v1/tasks/" + p.taskId() + "/segmentation-proposals/me/revisions",
                null, revA, Map.class);
        assertThat(revised.getStatusCode().value()).isEqualTo(201);
        long nextRevA = ((Number) revised.getBody().get("revision")).longValue();
        assertThat(submitProposal(p.world().annotatorALogin(), p.taskId(), nextRevA).getStatusCode().value()).isEqualTo(200);
        String newProposalA = String.valueOf(getProposal(p.world().annotatorALogin(), p.taskId()).get("segVersionId"));
        assertThat(newProposalA).isNotEqualTo(p.proposalA());

        List<Map<String, Object>> afterResubmit = api().get(p.adjudicator(),
                "/api/v1/tasks/" + p.taskId() + "/metrics", List.class).getBody();
        assertThat(afterResubmit).singleElement().satisfies(item -> assertThat(item)
                .containsEntry("id", metricId)
                .containsEntry("currentContextValid", false)
                .containsEntry("passesFormalGate", false));
    }
}
