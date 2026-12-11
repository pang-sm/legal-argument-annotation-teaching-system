package com.nju.lawarg.bootstrap;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.annotation.domain.MetricDefinition;
import com.nju.lawarg.annotation.infrastructure.MetricRepository;
import com.nju.lawarg.common.CodePoints;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.common.Json;
import com.nju.lawarg.guide.domain.GuideEntry;
import com.nju.lawarg.guide.domain.GuideVersion;
import com.nju.lawarg.guide.domain.LabelDefinition;
import com.nju.lawarg.guide.infrastructure.GuideRepository;
import com.nju.lawarg.identity.domain.UserAccount;
import com.nju.lawarg.identity.infrastructure.AccountRepository;
import com.nju.lawarg.identity.infrastructure.RoleGrantRepository;
import com.nju.lawarg.task.domain.AnnotationTask;
import com.nju.lawarg.task.domain.CaseDocument;
import com.nju.lawarg.task.domain.DocumentRevision;
import com.nju.lawarg.task.domain.ReasonScope;
import com.nju.lawarg.task.infrastructure.DocumentRepository;
import com.nju.lawarg.task.infrastructure.TaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * 首次启动时写入 v1.2 指南、演示账号与两份示例文书。
 * 演示口令仅用于本地课程演示，可通过 LAWARG_SEED_DEMO=false 关闭。
 */
@Component
public class DemoDataInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataInitializer.class);

    private final boolean enabled;
    private final String demoPassword;
    private final JdbcTemplate jdbc;
    private final AccountRepository accounts;
    private final RoleGrantRepository grants;
    private final GuideRepository guides;
    private final DocumentRepository documents;
    private final TaskRepository tasks;
    private final MetricRepository metrics;

    public DemoDataInitializer(@Value("${lawarg.seed.enabled:true}") boolean enabled,
                               @Value("${lawarg.seed.password:demo1234}") String demoPassword,
                               JdbcTemplate jdbc, AccountRepository accounts, RoleGrantRepository grants,
                               GuideRepository guides, DocumentRepository documents, TaskRepository tasks,
                               MetricRepository metrics) {
        this.enabled = enabled;
        this.demoPassword = demoPassword;
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.grants = grants;
        this.guides = guides;
        this.documents = documents;
        this.tasks = tasks;
        this.metrics = metrics;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        if (!enabled) {
            log.info("演示数据初始化已关闭");
            return;
        }
        seedGuide();
        UUID admin = ensureUser("admin", "系统管理员", Set.of("ADMIN"));
        UUID creator = ensureUser("creator", "任务创建者", Set.of("CREATOR"));
        UUID annotatorA = ensureUser("annotator_a", "标注员 A（李同学）", Set.of("ANNOTATOR", "STUDENT"));
        UUID annotatorB = ensureUser("annotator_b", "标注员 B（王同学）", Set.of("ANNOTATOR"));
        UUID adjudicator = ensureUser("adjudicator", "张老师", Set.of("ADJUDICATOR", "TEACHER"));
        ensureUser("student_a", "陈同学", Set.of("STUDENT"));
        ensureUser("student_b", "周同学", Set.of("STUDENT"));
        ensureUser("newuser", "未授权普通用户", Set.of());
        seedMetricDefinition();
        seedSampleTasks(creator, annotatorA, annotatorB, adjudicator);
        log.info("演示数据已就绪（账号 admin/creator/annotator_a/annotator_b/adjudicator/student_a/student_b）");
    }

    // ------------------------------------------------------------ 账号

    private UUID ensureUser(String login, String displayName, Set<String> roles) {
        return accounts.findByLoginName(login).map(UserAccount::id).orElseGet(() -> {
            UUID id = UUID.randomUUID();
            UserAccount account = new UserAccount(id, login, displayName,
                    new BCryptPasswordEncoder().encode(demoPassword), "ACTIVE", 0,
                    Instant.now(), Instant.now());
            accounts.insert(account);
            for (String role : roles) {
                grants.grant(id, role, id);
            }
            return id;
        });
    }

    // ------------------------------------------------------------ 指南

    private void seedGuide() {
        guides.lockActivation();
        if (guides.findActive().isPresent()) {
            return;
        }
        JsonNode seed = readJson("seed/guide-v1.2.json");
        String versionCode = seed.path("versionCode").asText("v1.2");
        String sourceHash = Hashes.sha256(Json.write(seed));
        UUID versionId = UUID.randomUUID();
        guides.insertVersion(new GuideVersion(versionId, versionCode, null, sourceHash, "DRAFT",
                null, null, Instant.now()));
        int ordinal = 0;
        for (JsonNode section : seed.path("sections")) {
            guides.insertEntry(new GuideEntry(UUID.randomUUID(), versionId,
                    section.path("sectionKey").asText(), section.path("title").asText(),
                    section.path("body").asText(""), null, ordinal++));
        }
        for (JsonNode label : seed.path("labels")) {
            guides.insertLabel(new LabelDefinition(UUID.randomUUID(), versionId,
                    label.path("code").asText(), label.path("baseType").asText(),
                    label.path("proposition").asBoolean(), label.path("sectionKey").asText(),
                    label.path("definition").asText("")));
        }
        UUID admin = accounts.findByLoginName("admin").map(UserAccount::id).orElse(null);
        if (admin == null) {
            admin = ensureUser("admin", "系统管理员", Set.of("ADMIN"));
        }
        guides.activate(versionId, admin);
        log.info("已登记并启用指南版本 {}", versionCode);
    }

    private void seedMetricDefinition() {
        if (metrics.findDefinitionByCode("BOUNDARY_JACCARD_V1").isPresent()) {
            return;
        }
        metrics.insertDefinition(new MetricDefinition(UUID.randomUUID(), "SCOPING",
                "segmentation_boundary",
                "边界点集合的 Jaccard 系数：|A∩B| / |A∪B|；多名标注员取两两平均值",
                "任一提案缺失该位置边界即视为不一致",
                "BOUNDARY_JACCARD_V1", "PROPOSED", null, null, Instant.now(),
                MetricDefinition.BOUNDARY_JACCARD, null, null, null));
    }

    // ------------------------------------------------------------ 示例任务

    private void seedSampleTasks(UUID creator, UUID annotatorA, UUID annotatorB, UUID adjudicator) {
        Long existing = jdbc.queryForObject("select count(*) from annotation_task", Long.class);
        if (existing != null && existing > 0) {
            return;
        }
        UUID guideId = guides.findActive().map(GuideVersion::id).orElse(null);
        if (guideId == null) {
            return;
        }
        ScopeSeed ordinary = seedDocument("ORDINARY", "虚构案例：服务合同争议（示范）",
                true, "seed/synthetic-ordinary.txt", "本院认为", "判决如下");
        ScopeSeed guiding = seedDocument("GUIDING", "虚构案例：咨询合同争议（示范）",
                false, "seed/synthetic-guiding.txt", "裁判理由", "裁判要旨");
        if (ordinary == null || guiding == null) {
            return;
        }

        UUID demoTail = UUID.randomUUID();
        AnnotationTask demo = new AnnotationTask(demoTail, "T-DEMO 劳务合同说理结构（示范）",
                ordinary.scopeId(), guideId, "DEMO", creator, null, null, null, null, null, "PREPARING", 0,
                Instant.now(), Instant.now());
        tasks.insert(demo);
        tasks.insertMember(demoTail, creator, "MANAGER");
        tasks.insertMember(demoTail, annotatorA, "ANNOTATOR");
        tasks.insertMember(demoTail, adjudicator, "ADJUDICATOR");

        UUID formalId = UUID.randomUUID();
        AnnotationTask formal = new AnnotationTask(formalId, "T-FORMAL 居间合同裁判理由标注",
                guiding.scopeId(), guideId, "FORMAL", creator, null, null, null, null, null, null, 0,
                Instant.now(), Instant.now());
        tasks.insert(formal);
        tasks.insertMember(formalId, creator, "MANAGER");
        tasks.insertMember(formalId, annotatorA, "ANNOTATOR");
        tasks.insertMember(formalId, annotatorB, "ANNOTATOR");
        tasks.insertMember(formalId, adjudicator, "ADJUDICATOR");
    }

    private record ScopeSeed(UUID documentId, UUID revisionId, UUID scopeId) {
    }

    private ScopeSeed seedDocument(String type, String title, boolean answerPublic, String resource,
                                   String startMarker, String endMarker) {
        String text;
        try {
            text = readText(resource);
        } catch (IOException e) {
            log.warn("示例文书 {} 读取失败：{}", resource, e.getMessage());
            return null;
        }
        int start = text.indexOf(startMarker);
        int endIdx = text.indexOf(endMarker);
        if (start < 0) {
            start = 0;
        }
        int end = endIdx < 0 ? text.length() : text.lastIndexOf('\n', endIdx);
        if (end <= start) {
            end = text.length();
        }
        int startCp = CodePoints.toCp(text, start);
        int endCp = CodePoints.toCp(text, end);
        String slice = CodePoints.substring(text, startCp, endCp).strip();
        int leading = CodePoints.length(CodePoints.substring(text, startCp, endCp))
                - CodePoints.length(CodePoints.substring(text, startCp, endCp).stripLeading());
        int adjustedStart = startCp + leading;
        int adjustedEnd = adjustedStart + CodePoints.length(slice);

        UUID documentId = UUID.randomUUID();
        UUID creatorId = accounts.findByLoginName("creator").map(UserAccount::id).orElseThrow();
        documents.insertDocument(new CaseDocument(documentId, type, title, null, answerPublic,
                creatorId, Instant.now()));
        documents.insertMetadata(documentId, type, com.nju.lawarg.task.domain.CaseMetadata.empty());
        UUID revisionId = UUID.randomUUID();
        documents.insertRevision(new DocumentRevision(revisionId, documentId, null, 1, text,
                Hashes.sha256(text), "内置示例文书", Instant.now()));
        UUID scopeId = UUID.randomUUID();
        documents.insertScope(new ReasonScope(scopeId, revisionId, adjustedStart, adjustedEnd,
                creatorId, Instant.now(), Hashes.sha256(text + ":" + adjustedStart + ":" + adjustedEnd)));
        return new ScopeSeed(documentId, revisionId, scopeId);
    }

    private JsonNode readJson(String resource) {
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            return Json.readTree(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("无法读取种子数据 " + resource, e);
        }
    }

    private String readText(String resource) throws IOException {
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            return CodePoints.normalizeNewlines(new String(in.readAllBytes(), StandardCharsets.UTF_8)).strip();
        }
    }
}
