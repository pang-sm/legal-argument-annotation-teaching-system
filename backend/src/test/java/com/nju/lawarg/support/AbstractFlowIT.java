package com.nju.lawarg.support;

import com.nju.lawarg.annotation.domain.MetricDefinition;
import com.nju.lawarg.annotation.infrastructure.MetricRepository;
import com.nju.lawarg.common.CodePoints;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** 端到端流程测试的共享步骤：建号、建任务、切割、标注、裁定。 */
public abstract class AbstractFlowIT extends AbstractIntegrationTest {

    @Autowired
    protected TestFixtures fixtures;

    @Autowired
    protected MetricRepository metricRepository;

    protected TestApi api;

    protected TestApi api() {
        if (api == null) {
            api = new TestApi(rest);
        }
        return api;
    }

    protected record World(String creatorLogin, String annotatorALogin, String annotatorBLogin,
                           String adjudicatorLogin, UUID creatorId, UUID annotatorAId,
                           UUID annotatorBId, UUID adjudicatorId, UUID guideId,
                           UUID scopeId, String reasonText) {
    }

    /** 建立四个角色账号、一个指南版本与一份文书范围。 */
    protected World world(String prefix) {
        String creator = uniqueLogin(prefix + "-creator");
        String a = uniqueLogin(prefix + "-ann-a");
        String b = uniqueLogin(prefix + "-ann-b");
        String adj = uniqueLogin(prefix + "-adj");
        UUID creatorId = fixtures.user(creator, "CREATOR");
        UUID aId = fixtures.user(a, "ANNOTATOR");
        UUID bId = fixtures.user(b, "ANNOTATOR");
        UUID adjId = fixtures.user(adj, "ADJUDICATOR");
        UUID guideId = fixtures.guide(creatorId);
        var document = fixtures.document(creatorId, TestFixtures.REASON_TEXT, false);
        return new World(creator, a, b, adj, creatorId, aId, bId, adjId, guideId,
                document.scopeId(), document.text());
    }

    protected TestApi.Session login(String login) {
        return api().login(login, DEMO_PASSWORD);
    }

    @SuppressWarnings("unchecked")
    protected Map<String, Object> createFormalTask(World world, String name) {
        var session = login(world.creatorLogin());
        ResponseEntity<Map> response = api().post(session, "/api/v1/tasks", Map.of(
                "name", name,
                "scopeId", world.scopeId().toString(),
                "guideVersionId", world.guideId().toString(),
                "kind", "FORMAL",
                "annotatorIds", List.of(world.annotatorAId().toString(), world.annotatorBId().toString()),
                "adjudicatorId", world.adjudicatorId().toString()), Map.class);
        assertThat(response.getStatusCode().value()).as(String.valueOf(response.getBody())).isEqualTo(201);
        return response.getBody();
    }

    /** Seeds an activity created before published-DEMO binding was required. */
    protected UUID legacyActivity(String name, UUID teacher, UUID scope, UUID guide, String text,
                                  List<Map<String, Object>> plan, List<UUID> learners) {
        UUID id = UUID.randomUUID();
        var segments = plan.stream().map(span -> {
            int start = (Integer) span.get("startCp");
            int end = (Integer) span.get("endCp");
            return Map.of("key", span.get("key"), "startCp", start, "endCp", end,
                    "quote", CodePoints.substring(text, start, end));
        }).toList();
        jdbc.update("""
                insert into teaching_activity(id,name,teacher_id,scope_id,guide_version_id,state,revision,segment_plan)
                values (?, ?, ?, ?, ?, 'CLOSED', 0, ?::jsonb)
                """, id, name, teacher, scope, guide, com.nju.lawarg.common.Json.write(segments));
        for (UUID learner : learners) {
            String eligibility = Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from role_grant where user_id=? and role_code='STUDENT' and revoked_at is null)
                    """, Boolean.class, learner)) ? "STUDENT" : "TRAINED_ANNOTATOR";
            jdbc.update("""
                    insert into activity_member(id,activity_id,learner_id,eligibility) values (gen_random_uuid(),?,?,?)
                    """, id, learner, eligibility);
        }
        return id;
    }

    protected record TeachingDemo(UUID task, UUID segmentation, UUID snapshot,
                                  String reviewerLogin, String annotatorLogin) {}

    protected TeachingDemo publishTeachingDemo(UUID creator, UUID scope, UUID guide, String text,
                                                 List<Map<String, Object>> spans) {
        String reviewer = uniqueLogin("demo-reviewer"), annotator = uniqueLogin("demo-annotator");
        UUID reviewerId = fixtures.user(reviewer, "ADJUDICATOR");
        UUID annotatorId = fixtures.user(annotator, "ANNOTATOR");
        UUID task = UUID.randomUUID(), segmentation = UUID.randomUUID(), snapshot = UUID.randomUUID();
        jdbc.update("""
                insert into annotation_task(id,name,scope_id,guide_version_id,kind,created_by,demo_state)
                values (?,'发布示范夹具',?,?,'DEMO',?,'IN_REVIEW')
                """, task, scope, guide, creator);
        jdbc.update("""
                insert into task_member(id,task_id,user_id,member_kind)
                values (gen_random_uuid(),?,?,'ADJUDICATOR'),(gen_random_uuid(),?,?,'ANNOTATOR')
                """, task, reviewerId, task, annotatorId);
        jdbc.update("""
                insert into segmentation_version(id,task_id,kind,state,scope_id,confirmed_by,content_hash)
                values (?,?,'UNIFIED','CONFIRMED',?,?,?)
                """, segmentation, task, scope, reviewerId, "a".repeat(64));
        int ordinal = 0;
        for (var span : spans) {
            int start = (int) span.get("startCp"), end = (int) span.get("endCp");
            jdbc.update("""
                    insert into segment(id,seg_version_id,ordinal,start_cp,end_cp,quote_text)
                    values (gen_random_uuid(),?,?,?,?,?)
                    """, segmentation, ++ordinal, start, end, CodePoints.substring(text, start, end));
        }
        jdbc.update("""
                insert into annotation_snapshot(id,task_id,source_kind,seg_version_id,guide_version_id,content_hash)
                values (?,?,'DEMO',?,?,?)
                """, snapshot, task, segmentation, guide, "b".repeat(64));
        jdbc.update("update annotation_task set active_seg_id=?, demo_prepared_id=?, demo_prepared_revision=1 where id=?",
                segmentation, snapshot, task);
        assertThat(api().postWrite(login(reviewer), "/api/v1/tasks/" + task + "/demo-publications",
                Map.of("segVersionId", segmentation, "graphConfirmed", true, "reviewNote", "合成夹具审核"),
                1L, Map.class).getStatusCode().value()).isEqualTo(200);
        return new TeachingDemo(task, segmentation, snapshot, reviewer, annotator);
    }

    protected UUID teachingActivity(TestApi.Session teacher, String name, TeachingDemo demo, List<UUID> learners) {
        var created = idempotentPost(teacher, "/api/v1/activities",
                Map.of("name", name, "demoSnapshotId", demo.snapshot(), "memberIds", learners), UUID.randomUUID(), Map.class);
        assertThat(created.getStatusCode().value()).as("%s", created.getBody()).isEqualTo(201);
        return UUID.fromString(created.getBody().get("id").toString());
    }

    protected ResponseEntity<Map> teachingActivityWrite(TestApi.Session teacher, String path, String suffix,
                                                         HttpMethod method, Object body) {
        var current = api().get(teacher, path, Map.class);
        assertThat(current.getStatusCode().value()).isEqualTo(200);
        var headers = api().headers(teacher, true);
        headers.setIfMatch(current.getHeaders().getETag());
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        return rest.exchange(path + suffix, method, new HttpEntity<>(body, headers), Map.class);
    }

    protected <T> ResponseEntity<T> idempotentPost(TestApi.Session session, String path, Object body,
                                                   UUID key, Class<T> type) {
        HttpHeaders headers = api().headers(session, true);
        headers.set("Idempotency-Key", key.toString());
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), type);
    }

    protected ResponseEntity<Map> changeTaskMembers(TestApi.Session actor, String taskPath, Object body) {
        var current = api().get(actor, taskPath, Map.class);
        assertThat(current.getStatusCode().value()).isEqualTo(200);
        HttpHeaders headers = api().headers(actor, true);
        headers.set(HttpHeaders.IF_MATCH, current.getHeaders().getETag());
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        return rest.exchange(taskPath + "/members", HttpMethod.PATCH, new HttpEntity<>(body, headers), Map.class);
    }

    protected List<Map<String, Object>> defaultSpans(String reasonText) {
        int length = CodePoints.length(reasonText);
        int first = Math.max(1, length / 3);
        int second = Math.max(first + 1, (length * 2) / 3);
        List<Map<String, Object>> spans = new ArrayList<>();
        spans.add(Map.of("startCp", 0, "endCp", first));
        spans.add(Map.of("startCp", first, "endCp", second));
        spans.add(Map.of("startCp", second, "endCp", length));
        return spans;
    }

    @SuppressWarnings("unchecked")
    protected Map<String, Object> saveProposal(String login, UUID taskId, List<Map<String, Object>> spans,
                                               long ifMatch) {
        var session = login(login);
        ResponseEntity<Map> response = api().put(session,
                "/api/v1/tasks/" + taskId + "/segmentation-proposals/me",
                Map.of("spans", spans), ifMatch, Map.class);
        assertThat(response.getStatusCode().value()).as(String.valueOf(response.getBody())).isEqualTo(200);
        return response.getBody();
    }

    @SuppressWarnings("unchecked")
    protected ResponseEntity<Map> submitProposal(String login, UUID taskId, long revision) {
        var session = login(login);
        HttpHeaders headers = api().headers(session, true);
        headers.setIfMatch("\"" + revision + "\"");
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        return rest.exchange("/api/v1/tasks/" + taskId + "/segmentation-proposals/me/submit",
                HttpMethod.POST, new HttpEntity<>(Map.of(), headers), Map.class);
    }

    /** 每个用例登记一份新的指标口径，避免用例之间相互“已确认”。 */
    protected UUID newMetricDefinition() {
        UUID id = UUID.randomUUID();
        metricRepository.insertDefinition(new MetricDefinition(id, "SCOPING",
                "segmentation_boundary", "边界点集合 Jaccard 系数",
                "缺失即不一致", "BJ_" + id.toString().substring(0, 8) + "_" + (System.nanoTime() % 100000), "PROPOSED",
                null, null, Instant.now(), MetricDefinition.BOUNDARY_JACCARD, null, null, null));
        return id;
    }

    protected void confirmMetricDefinition(UUID adminId, UUID definitionId) {
        metricRepository.confirmDefinition(definitionId, adminId, "隔离测试夹具，不是领域批准",
                "测试夹具", java.time.LocalDate.of(2020, 1, 1));
    }

    @SuppressWarnings("unchecked")
    protected ResponseEntity<Map> recordMetric(TestApi.Session adjudicator, UUID taskId,
                                               UUID definitionId, List<String> proposalIds) {
        return api().post(adjudicator, "/api/v1/tasks/" + taskId + "/metrics", Map.of(
                "definitionId", definitionId.toString(),
                "proposalIds", proposalIds,
                "evidence", "两名标注员独立切割边界比对"), Map.class);
    }

    @SuppressWarnings("unchecked")
    protected ResponseEntity<Map> confirmUnified(TestApi.Session adjudicator, UUID taskId,
                                                 List<String> proposalIds,
                                                 List<Map<String, Object>> spans, UUID metricId) {
        Long revision = jdbc.queryForObject("select revision from annotation_task where id=?", Long.class, taskId);
        return versionedPost(adjudicator, "/api/v1/tasks/" + taskId + "/unified-segmentations", Map.of(
                "proposalIds", proposalIds,
                "spans", spans,
                "metricId", metricId.toString(),
                "reason", "按一致切割、不一致择一、遗漏补充、错误纠正四项原则确定",
                "operationId", UUID.randomUUID().toString()), revision);
    }

    @SuppressWarnings("rawtypes")
    protected ResponseEntity<Map> versionedPost(TestApi.Session session, String path, Object body, Long revision) {
        HttpHeaders headers = api().headers(session, true);
        if (revision != null) {
            headers.setIfMatch("\"" + revision + "\"");
        }
        if (path.endsWith("/unified-segmentations") && body instanceof Map<?, ?> payload) {
            Map<Object, Object> business = new LinkedHashMap<>(payload);
            Object key = business.remove("operationId");
            headers.set("Idempotency-Key", key == null ? UUID.randomUUID().toString() : key.toString());
            return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(business, headers), Map.class);
        }
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    @SuppressWarnings("unchecked")
    protected UUID unifiedSegmentationId(UUID taskId, TestApi.Session adjudicator) {
        Map<String, Object> draft = api().get(adjudicator,
                "/api/v1/tasks/" + taskId + "/adjudication-draft", Map.class).getBody();
        return UUID.fromString(String.valueOf(draft.get("segVersionId")));
    }

    @SuppressWarnings("unchecked")
    protected Map<String, Object> getProposal(String login, UUID taskId) {
        ResponseEntity<Map> response = api().get(login(login),
                "/api/v1/tasks/" + taskId + "/segmentation-proposals/me", Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return response.getBody();
    }

    /** 读取统一切割的片段 ID，构造要素与关系。 */
    @SuppressWarnings("unchecked")
    protected Map<String, Object> getDraft(String login, UUID taskId) {
        ResponseEntity<Map> response = api().get(login(login), "/api/v1/tasks/" + taskId + "/drafts/me", Map.class);
        assertThat(response.getStatusCode().value()).as(String.valueOf(response.getBody())).isEqualTo(200);
        return response.getBody();
    }

    @SuppressWarnings("unchecked")
    protected ResponseEntity<Map> saveDraft(String login, UUID taskId, List<Map<String, Object>> elements,
                                            List<Map<String, Object>> relationNodes, List<String> roots,
                                            long ifMatch) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("elements", elements);
        body.put("relationNodes", relationNodes);
        body.put("roots", roots);
        return api().put(login(login), "/api/v1/tasks/" + taskId + "/drafts/me", body, ifMatch, Map.class);
    }

    @SuppressWarnings("unchecked")
    protected ResponseEntity<Map> submitAnnotation(String login, UUID taskId, long draftRevision,
                                                   UUID segVersionId) {
        return submitAnnotation(login, taskId, draftRevision, segVersionId, UUID.randomUUID());
    }

    @SuppressWarnings("unchecked")
    protected ResponseEntity<Map> submitAnnotation(String login, UUID taskId, long draftRevision,
                                                   UUID segVersionId, UUID operationId) {
        var headers = api().headers(login(login), true);
        headers.setIfMatch("\"" + draftRevision + "\"");
        headers.set("Idempotency-Key", operationId.toString());
        return rest.exchange("/api/v1/tasks/" + taskId + "/submissions", HttpMethod.POST,
                new HttpEntity<>(Map.of("segVersionId", segVersionId), headers), Map.class);
    }

    /** 建立指定正文的测试世界，便于精确构造一致性边界。 */
    protected World worldWithText(String prefix, String text) {
        String creator = uniqueLogin(prefix + "-creator");
        String a = uniqueLogin(prefix + "-ann-a");
        String b = uniqueLogin(prefix + "-ann-b");
        String adj = uniqueLogin(prefix + "-adj");
        UUID creatorId = fixtures.user(creator, "CREATOR");
        UUID aId = fixtures.user(a, "ANNOTATOR");
        UUID bId = fixtures.user(b, "ANNOTATOR");
        UUID adjId = fixtures.user(adj, "ADJUDICATOR");
        UUID guideId = fixtures.guide(creatorId);
        var document = fixtures.document(creatorId, text, false);
        return new World(creator, a, b, adj, creatorId, aId, bId, adjId, guideId,
                document.scopeId(), document.text());
    }

    protected World withScope(World world, UUID scopeId) {
        return new World(world.creatorLogin(), world.annotatorALogin(), world.annotatorBLogin(),
                world.adjudicatorLogin(), world.creatorId(), world.annotatorAId(), world.annotatorBId(),
                world.adjudicatorId(), world.guideId(), scopeId, world.reasonText());
    }

    protected static List<Map<String, Object>> spans(int... ends) {
        List<Map<String, Object>> out = new ArrayList<>();
        int start = 0;
        for (int end : ends) {
            out.add(Map.of("startCp", start, "endCp", end));
            start = end;
        }
        return out;
    }

    protected static List<Map<String, Object>> elements(String... segmentAndLabel) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i + 1 < segmentAndLabel.length; i += 2) {
            out.add(Map.of("segmentId", segmentAndLabel[i], "labelCode", segmentAndLabel[i + 1]));
        }
        return out;
    }

    protected static Map<String, Object> relation(String id, String kind, List<Map<String, Object>> args) {
        return Map.of("id", id, "kind", kind, "args", args);
    }

    protected static Map<String, Object> argSegment(String segmentId) {
        return Map.of("segmentId", segmentId);
    }

    protected static Map<String, Object> argRelation(String relationId) {
        return Map.of("relationId", relationId);
    }
}
