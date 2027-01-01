package com.nju.lawarg;

import com.nju.lawarg.support.TestApi;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** DEMO 示范：允许单人准备，但必须经指定审核人人工审核后发布，不适用一致率门槛。 */
class DemoReviewIT extends SupportFlows {

    @Test
    @SuppressWarnings("unchecked")
    void demoCanBePreparedByOneAnnotatorButPublishesOnlyAfterReview() {
        String creator = uniqueLogin("demo-creator");
        String annotator = uniqueLogin("demo-ann");
        String reviewer = uniqueLogin("demo-reviewer");
        UUID creatorId = fixtures.user(creator, "CREATOR");
        UUID annotatorId = fixtures.user(annotator, "ANNOTATOR");
        UUID reviewerId = fixtures.user(reviewer, "ADJUDICATOR");
        UUID guideId = fixtures.guide(creatorId);
        var document = fixtures.document(creatorId, "甲".repeat(60), true);

        TestApi.Session creatorSession = login(creator);
        ResponseEntity<Map> created = api().post(creatorSession, "/api/v1/tasks", Map.of(
                "name", "DEMO 单人事先准备",
                "scopeId", document.scopeId().toString(),
                "guideVersionId", guideId.toString(),
                "kind", "DEMO",
                "annotatorIds", List.of(annotatorId.toString()),
                "adjudicatorId", reviewerId.toString()), Map.class);
        assertThat(created.getStatusCode().value()).as(String.valueOf(created.getBody())).isEqualTo(201);
        UUID taskId = UUID.fromString(String.valueOf(created.getBody().get("id")));
        assertThat(created.getBody().get("demoState")).isEqualTo("PREPARING");

        List<Map<String, Object>> spans = spans(20, 40, 60);
        saveProposal(annotator, taskId, spans, 0);
        saveProposal(annotator, taskId, spans, 1);
        long revision = ((Number) getProposal(annotator, taskId).get("revision")).longValue();
        assertThat(submitProposal(annotator, taskId, revision).getStatusCode().value()).isEqualTo(200);
        String proposalId = String.valueOf(getProposal(annotator, taskId).get("segVersionId"));

        TestApi.Session reviewerSession = login(reviewer);
        ResponseEntity<Map> unified = confirmUnified(reviewerSession, taskId, List.of(proposalId),
                spans, UUID.randomUUID());
        assertThat(unified.getStatusCode().value()).as(String.valueOf(unified.getBody())).isEqualTo(200);
        UUID segVersionId = UUID.fromString(String.valueOf(unified.getBody().get("unifiedId")));

        Map<String, Object> draft = getDraft(annotator, taskId);
        List<Map<String, Object>> segments = (List<Map<String, Object>>) draft.get("segments");
        List<Map<String, Object>> elements = new java.util.ArrayList<>();
        for (var segment : segments) {
            elements.add(Map.of("segmentId", segment.get("segmentId"), "labelCode", "SF"));
        }
        var saved = saveDraft(annotator, taskId, elements, List.of(), List.of(), 0);
        assertThat(saved.getStatusCode().value()).as(String.valueOf(saved.getBody())).isEqualTo(200);
        var submitted = submitAnnotation(annotator, taskId,
                ((Number) saved.getBody().get("revision")).longValue(), segVersionId);
        assertThat(submitted.getStatusCode().value()).as(String.valueOf(submitted.getBody())).isEqualTo(200);
        String snapshotId = String.valueOf(submitted.getBody().get("snapshotId"));
        for (var actor : List.of(creatorSession, reviewerSession, login(annotator))) {
            var page = api().get(actor, "/api/v1/tasks?kind=DEMO&stage=ADJUDICATION", Map.class).getBody();
            assertThat(page).containsEntry("total", 1);
            var item = (Map<?, ?>) ((List<?>) page.get("items")).getFirst();
            assertThat(item.get("id")).isEqualTo(taskId.toString());
            assertThat(item.get("submittedCount")).isEqualTo(1);
            assertThat(item.containsKey("comparisonRoundState")).isFalse();
        }

        for (String segmentId : segments.stream().map(s -> String.valueOf(s.get("segmentId"))).toList()) {
            decide(reviewerSession, taskId, Map.of(
                    "targetKind", "ELEMENT",
                    "targetKey", segmentId,
                    "sourceSnapshotId", snapshotId,
                    "sourceItemId", segmentId,
                    "action", "ADOPT",
                    "reason", "审核采纳示范标注"));
        }
        reviewGraph(reviewerSession, taskId, segVersionId,
                "审核示范图", revision(adjudicationDraft(reviewerSession, taskId)));
        Map<String, Object> adjudication = adjudicationDraft(reviewerSession, taskId);
        ResponseEntity<Map> finalized = finalizeTask(reviewerSession, taskId,
                ((Number) adjudication.get("revision")).longValue(), true);
        assertThat(finalized.getStatusCode().value()).as(String.valueOf(finalized.getBody())).isEqualTo(200);
        UUID preparedId = UUID.fromString(finalized.getBody().get("finalSnapshotId").toString());
        assertThat(jdbc.queryForObject("select source_kind from annotation_snapshot where id=?", String.class, preparedId))
                .isEqualTo("DEMO");
        assertThat(api().get(creatorSession, "/api/v1/tasks/" + taskId, Map.class).getBody())
                .doesNotContainKeys("currentFinalId", "publishedDemoId");

        // 未审核前不能出现在示范列表
        List<Map<String, Object>> before = api().get(login(annotator), "/api/v1/demo-samples",
                List.class).getBody();
        assertThat(before).noneMatch(m -> taskId.toString().equals(m.get("id")));

        ResponseEntity<Map> submittedForReview = api().post(creatorSession,
                "/api/v1/tasks/" + taskId + "/demo/submit", Map.of(), Map.class);
        assertThat(submittedForReview.getStatusCode().value()).isEqualTo(200);

        // 未指定审核人不能发布
        ResponseEntity<Map> forbidden = api().post(login(annotator), "/api/v1/tasks/" + taskId + "/demo/review",
                Map.of("approve", true, "note", "自审"), Map.class);
        assertThat(forbidden.getStatusCode().value()).isEqualTo(403);

        var blankRejection = api().post(reviewerSession, "/api/v1/tasks/" + taskId + "/demo/review",
                Map.of("approve", false, "note", "\u00a0\u202f"), Map.class);
        assertThat(blankRejection.getStatusCode().value()).isEqualTo(422);
        assertThat(blankRejection.getBody()).containsEntry("code", "MISSING_REASON");

        var rejected = api().post(reviewerSession, "/api/v1/tasks/" + taskId + "/demo/review",
                Map.of("approve", false, "note", "人工退回复核"), Map.class);
        assertThat(rejected.getStatusCode().value()).isEqualTo(200);
        assertThat(rejected.getBody()).containsEntry("demoState", "REJECTED");
        List<Map<String, Object>> afterRejection = api().get(login(annotator), "/api/v1/demo-samples", List.class).getBody();
        assertThat(afterRejection).noneMatch(m -> taskId.toString().equals(m.get("id")));
        assertThat(api().post(creatorSession, "/api/v1/tasks/" + taskId + "/demo/submit", Map.of(), Map.class)
                .getStatusCode().value()).isEqualTo(200);

        String publicationPath = "/api/v1/tasks/" + taskId + "/demo-publications";
        var publicationBody = Map.of("segVersionId", segVersionId, "graphConfirmed", true,
                "reviewNote", "已人工核对示范答案");
        assertThat(api().post(reviewerSession, publicationPath, publicationBody, Map.class)
                .getStatusCode().value()).isEqualTo(428);
        var headers = api().headers(reviewerSession, true);
        headers.set("If-Match", "\"" + (revision(adjudication) + 1) + "\"");
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        assertThat(rest.exchange(publicationPath, HttpMethod.POST, new HttpEntity<>(publicationBody, headers),
                Map.class).getStatusCode().value()).isEqualTo(412);
        headers.set("If-Match", "\"" + revision(adjudication) + "\"");
        var incomplete = new java.util.HashMap<String, Object>(publicationBody);
        incomplete.put("graphConfirmed", false);
        assertThat(rest.exchange(publicationPath, HttpMethod.POST, new HttpEntity<>(incomplete, headers),
                Map.class).getStatusCode().value()).isEqualTo(422);
        var blankReview = new java.util.HashMap<String, Object>(publicationBody);
        blankReview.put("reviewNote", "\u00a0\u202f");
        var missingNote = rest.exchange(publicationPath, HttpMethod.POST, new HttpEntity<>(blankReview, headers), Map.class);
        assertThat(missingNote.getStatusCode().value()).isEqualTo(422);
        assertThat(missingNote.getBody()).containsEntry("code", "MISSING_REASON");
        var approved = rest.exchange(publicationPath, HttpMethod.POST, new HttpEntity<>(publicationBody, headers), Map.class);
        assertThat(approved.getStatusCode().value()).isEqualTo(200);
        assertThat(approved.getBody()).containsEntry("demoState", "PUBLISHED")
                .containsEntry("snapshotId", preparedId.toString())
                .containsEntry("publishedDemoId", preparedId.toString());
        assertThat(rest.exchange(publicationPath, HttpMethod.POST, new HttpEntity<>(publicationBody, headers),
                Map.class).getBody()).isEqualTo(approved.getBody());
        assertThat(jdbc.queryForObject("select published_demo_id from annotation_task where id=?", UUID.class, taskId))
                .isEqualTo(preparedId);
        var reviewedResult = api().get(reviewerSession, "/api/v1/tasks/" + taskId + "/results/" + preparedId, Map.class);
        assertThat(reviewedResult.getStatusCode().value()).isEqualTo(200);
        var reviewedProvenance = com.nju.lawarg.common.Json.mapper().valueToTree(reviewedResult.getBody())
                .at("/result/provenance");
        assertThat(reviewedProvenance.path("sourceKind").asText()).isEqualTo("DEMO");
        assertThat(reviewedProvenance.path("decisions").isArray()).isTrue();


        List<Map<String, Object>> after = api().get(login(annotator), "/api/v1/demo-samples",
                List.class).getBody();
        assertThat(after).extracting(m -> m.get("id")).contains(taskId.toString());
        String learner = uniqueLogin("demo-unassigned-student");
        fixtures.user(learner, "STUDENT");
        List<Map<String, Object>> publicSamples = api().get(login(learner), "/api/v1/demo-samples", List.class).getBody();
        assertThat(publicSamples).extracting(m -> m.get("id")).contains(taskId.toString());
        assertThat(publicSamples).allSatisfy(sample ->
                assertThat(sample).doesNotContainKeys("myDraftSubmitted", "myProposalState", "comparisonRoundState"));
        var result = api().get(login(learner), "/api/v1/tasks/" + taskId + "/results/" + preparedId, String.class);
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getBody()).contains("\"sourceKind\":\"DEMO\"");

        var replacement = finalizeTask(reviewerSession, taskId, revision(adjudicationDraft(reviewerSession, taskId)), true);
        assertThat(replacement.getStatusCode().value()).isEqualTo(200);
        assertThat(api().get(creatorSession, "/api/v1/tasks/" + taskId, Map.class).getBody().get("demoState"))
                .isEqualTo("PREPARING");
        assertThat(jdbc.queryForObject("select published_demo_id from annotation_task where id=?", UUID.class, taskId))
                .isNull();
        assertThat(api().get(login(learner), "/api/v1/tasks/" + taskId + "/results/"
                + replacement.getBody().get("finalSnapshotId"), Map.class).getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void demoCannotBePublishedWithoutFinalResult() {
        String creator = uniqueLogin("demo2-creator");
        String annotator = uniqueLogin("demo2-ann");
        String reviewer = uniqueLogin("demo2-reviewer");
        UUID creatorId = fixtures.user(creator, "CREATOR");
        UUID annotatorId = fixtures.user(annotator, "ANNOTATOR");
        UUID reviewerId = fixtures.user(reviewer, "ADJUDICATOR");
        UUID guideId = fixtures.guide(creatorId);
        var document = fixtures.document(creatorId, "乙".repeat(40), true);
        TestApi.Session creatorSession = login(creator);
        ResponseEntity<Map> created = api().post(creatorSession, "/api/v1/tasks", Map.of(
                "name", "DEMO 未完成",
                "scopeId", document.scopeId().toString(),
                "guideVersionId", guideId.toString(),
                "kind", "DEMO",
                "annotatorIds", List.of(annotatorId.toString()),
                "adjudicatorId", reviewerId.toString()), Map.class);
        UUID taskId = UUID.fromString(String.valueOf(created.getBody().get("id")));

        api().post(creatorSession, "/api/v1/tasks/" + taskId + "/demo/submit", Map.of(), Map.class);
        ResponseEntity<Map> approved = api().post(login(reviewer),
                "/api/v1/tasks/" + taskId + "/demo/review",
                Map.of("approve", true, "note", "无最终结果"), Map.class);
        assertThat(approved.getStatusCode().value()).isEqualTo(409);
        assertThat(approved.getBody().get("code")).isEqualTo("NO_FINAL_RESULT");
    }

    @Test
    @SuppressWarnings("unchecked")
    void demoAutomaticComparisonDoesNotMistakeSameAnnotatorHistoryForIndependentDisagreement() {
        String creator = uniqueLogin("demo3-creator");
        String annotatorA = uniqueLogin("demo3-anna");
        String annotatorB = uniqueLogin("demo3-annb");
        String reviewer = uniqueLogin("demo3-reviewer");
        UUID creatorId = fixtures.user(creator, "CREATOR");
        UUID annotatorAId = fixtures.user(annotatorA, "ANNOTATOR");
        UUID annotatorBId = fixtures.user(annotatorB, "ANNOTATOR");
        UUID reviewerId = fixtures.user(reviewer, "ADJUDICATOR");
        UUID guideId = fixtures.guide(creatorId);
        var document = fixtures.document(creatorId, "丙".repeat(40), true);

        TestApi.Session creatorSession = login(creator);
        ResponseEntity<Map> created = api().post(creatorSession, "/api/v1/tasks", Map.of(
                "name", "DEMO 多版本来源核对",
                "scopeId", document.scopeId().toString(),
                "guideVersionId", guideId.toString(),
                "kind", "DEMO",
                "annotatorIds", List.of(annotatorAId.toString(), annotatorBId.toString()),
                "adjudicatorId", reviewerId.toString()), Map.class);
        UUID taskId = UUID.fromString(String.valueOf(created.getBody().get("id")));
        List<Map<String, Object>> spans = spans(20, 40);
        saveProposal(annotatorA, taskId, spans, 0);
        long propRev = ((Number) getProposal(annotatorA, taskId).get("revision")).longValue();
        submitProposal(annotatorA, taskId, propRev);
        String proposalId = String.valueOf(getProposal(annotatorA, taskId).get("segVersionId"));

        TestApi.Session reviewerSession = login(reviewer);
        var unified = confirmUnified(reviewerSession, taskId, List.of(proposalId), spans, UUID.randomUUID());
        UUID segVersionId = UUID.fromString(String.valueOf(unified.getBody().get("unifiedId")));

        List<Map<String, Object>> segments = (List<Map<String, Object>>) getDraft(annotatorA, taskId).get("segments");
        String seg1 = String.valueOf(segments.get(0).get("segmentId"));
        String seg2 = String.valueOf(segments.get(1).get("segmentId"));

        var savedV1 = saveDraft(annotatorA, taskId, List.of(
                Map.of("segmentId", seg1, "labelCode", "SF"),
                Map.of("segmentId", seg2, "labelCode", "SF")), List.of(), List.of(), 0);
        var subV1 = submitAnnotation(annotatorA, taskId, ((Number) savedV1.getBody().get("revision")).longValue(), segVersionId);
        String snapA1 = String.valueOf(subV1.getBody().get("snapshotId"));

        var savedV2 = saveDraft(annotatorA, taskId, List.of(
                Map.of("segmentId", seg1, "labelCode", "GF"),
                Map.of("segmentId", seg2, "labelCode", "SF")), List.of(), List.of(),
                ((Number) savedV1.getBody().get("revision")).longValue());
        var subV2 = submitAnnotation(annotatorA, taskId, ((Number) savedV2.getBody().get("revision")).longValue(), segVersionId);
        String snapA2 = String.valueOf(subV2.getBody().get("snapshotId"));

        // 仅有同一准备人的两次提交时，默认自动对比不得将旧版误判为独立人员分歧
        var singleAuthorCmp = api().post(reviewerSession, "/api/v1/tasks/" + taskId + "/comparisons",
                Map.of("segVersionId", segVersionId), Map.class).getBody();
        assertThat((List<?>) singleAuthorCmp.get("differences")).isEmpty();

        // 显式指定两个历史快照时，仍保留版本间差异比对能力
        var explicitHistoryCmp = api().post(reviewerSession, "/api/v1/tasks/" + taskId + "/comparisons",
                Map.of("segVersionId", segVersionId, "snapshotIds", List.of(snapA1, snapA2)), Map.class).getBody();
        assertThat((List<?>) explicitHistoryCmp.get("differences")).hasSize(1);

        // 第二位人员提交与 A 最新版一致的结果时，旧快照 snapA1 不应制造虚假分歧
        var savedB = saveDraft(annotatorB, taskId, List.of(
                Map.of("segmentId", seg1, "labelCode", "GF"),
                Map.of("segmentId", seg2, "labelCode", "SF")), List.of(), List.of(), 0);
        String snapB1 = String.valueOf(submitAnnotation(annotatorB, taskId,
                ((Number) savedB.getBody().get("revision")).longValue(), segVersionId).getBody().get("snapshotId"));
        var twoAuthorCmp = api().post(reviewerSession, "/api/v1/tasks/" + taskId + "/comparisons",
                Map.of("segVersionId", segVersionId), Map.class).getBody();
        List<Map<String, Object>> pairs = (List<Map<String, Object>>) twoAuthorCmp.get("differences");
        assertThat(pairs).hasSize(1);
        assertThat(List.of(pairs.getFirst().get("snapshotA"), pairs.getFirst().get("snapshotB")))
                .containsExactlyInAnyOrder(snapA2, snapB1);
        assertThat(((Map<?, ?>) pairs.getFirst().get("report")).get("totalDifferences")).isEqualTo(0);
    }
}
