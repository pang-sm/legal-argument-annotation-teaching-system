package com.nju.lawarg.support;

import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.guide.application.GuideService;
import com.nju.lawarg.guide.domain.GuideVersion;
import com.nju.lawarg.guide.infrastructure.GuideRepository;
import com.nju.lawarg.identity.domain.UserAccount;
import com.nju.lawarg.identity.infrastructure.AccountRepository;
import com.nju.lawarg.identity.infrastructure.RoleGrantRepository;
import com.nju.lawarg.task.domain.CaseDocument;
import com.nju.lawarg.task.domain.DocumentRevision;
import com.nju.lawarg.task.domain.ReasonScope;
import com.nju.lawarg.task.infrastructure.DocumentRepository;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 集成测试的数据准备：直接写入稳定账号、指南与示例文书。 */
@Component
public class TestFixtures {

    public static final String REASON_TEXT = "依法成立的合同，自成立时生效。当事人应当按照约定全面履行自己的义务。"
            + "本案中，原、被告之间系劳务合同关系，原告已依约提供劳务。";

    private static final String FIXTURE_PASSWORD_HASH =
            new BCryptPasswordEncoder().encode(AbstractIntegrationTest.DEMO_PASSWORD);

    private final AccountRepository accounts;
    private final RoleGrantRepository grants;
    private final GuideService guides;
    private final GuideRepository guideRepository;
    private final DocumentRepository documents;

    public TestFixtures(AccountRepository accounts, RoleGrantRepository grants, GuideService guides,
                        GuideRepository guideRepository, DocumentRepository documents) {
        this.accounts = accounts;
        this.grants = grants;
        this.guides = guides;
        this.guideRepository = guideRepository;
        this.documents = documents;
    }

    public UUID user(String login, String... roles) {
        UUID id = accounts.findByLoginName(login).map(UserAccount::id).orElseGet(() -> {
            UUID newId = UUID.randomUUID();
            accounts.insert(new UserAccount(newId, login, login + " 显示名",
                    FIXTURE_PASSWORD_HASH,
                    "ACTIVE", 0, Instant.now(), Instant.now()));
            return newId;
        });
        for (String role : roles) {
            if (!grants.activeRoles(id).contains(role)) {
                grants.grant(id, role, id);
            }
        }
        return id;
    }

    /** 每个测试上下文只登记一次指南并启用。 */
    public synchronized UUID guide(UUID adminId) {
        return guides.listVersions().stream()
                .filter(GuideVersion::active)
                .findFirst()
                .map(GuideVersion::id)
                .orElseGet(() -> {
                    com.fasterxml.jackson.databind.JsonNode seed;
                    try {
                        seed = com.nju.lawarg.common.Json.readTree(new org.springframework.core.io.ClassPathResource(
                                "seed/guide-v1.2.json").getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
                    } catch (java.io.IOException e) {
                        throw new IllegalStateException("无法读取测试指南字典", e);
                    }
                    List<GuideService.SectionInput> sections = new java.util.ArrayList<>();
                    seed.path("sections").forEach(s -> sections.add(new GuideService.SectionInput(
                            s.path("sectionKey").asText(), s.path("title").asText(), s.path("body").asText(), null)));
                    List<GuideService.LabelInput> labels = new java.util.ArrayList<>();
                    seed.path("labels").forEach(l -> labels.add(new GuideService.LabelInput(
                            l.path("code").asText(), l.path("baseType").asText(), l.path("proposition").asBoolean(),
                            l.path("sectionKey").asText(), l.path("definition").asText())));
                    UUID id = UUID.randomUUID();
                    guideRepository.insertVersion(new GuideVersion(id, "v1.2-test", null, Hashes.sha256("test-source"),
                            "DRAFT", null, null, Instant.now()));
                    for (int i = 0; i < sections.size(); i++) {
                        var section = sections.get(i);
                        guideRepository.insertEntry(new com.nju.lawarg.guide.domain.GuideEntry(UUID.randomUUID(), id,
                                section.sectionKey(), section.title(), section.body(), section.exampleRef(), i));
                    }
                    labels.forEach(label -> guideRepository.insertLabel(new com.nju.lawarg.guide.domain.LabelDefinition(
                            UUID.randomUUID(), id, label.code(), label.baseType(), label.proposition(), label.sectionKey(),
                            label.definition())));
                    guideRepository.activate(id, adminId);
                    return id;
                });
    }

    public record DocumentFixture(UUID documentId, UUID revisionId, UUID scopeId, String text) {
    }

    public DocumentFixture document(UUID creatorId, String text, boolean answerPublic) {
        UUID documentId = UUID.randomUUID();
        documents.insertDocument(new CaseDocument(documentId, "ORDINARY", "测试案例", null, answerPublic,
                creatorId, Instant.now()));
        documents.insertMetadata(documentId, "ORDINARY", com.nju.lawarg.task.domain.CaseMetadata.empty());
        UUID revisionId = UUID.randomUUID();
        documents.insertRevision(new DocumentRevision(revisionId, documentId, null, 1, text,
                Hashes.sha256(text), "测试", Instant.now()));
        UUID scopeId = UUID.randomUUID();
        documents.insertScope(new ReasonScope(scopeId, revisionId, 0,
                com.nju.lawarg.common.CodePoints.length(text), creatorId, Instant.now(),
                Hashes.sha256("scope:" + text)));
        return new DocumentFixture(documentId, revisionId, scopeId, text);
    }
}
