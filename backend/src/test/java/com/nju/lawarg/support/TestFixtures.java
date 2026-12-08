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
                    new BCryptPasswordEncoder().encode(AbstractIntegrationTest.DEMO_PASSWORD),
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
                    GuideVersion version = guides.register(adminId, "v1.2-test", "test-source",
                            List.of(new GuideService.SectionInput("scope", "标注范围",
                                            "裁判理由部分", null),
                                    new GuideService.SectionInput("granularity", "颗粒度",
                                            "以句号、分号为单位", null),
                                    new GuideService.SectionInput("proposition", "命题类型",
                                            "SF/GF/SM/GM", null),
                                    new GuideService.SectionInput("relations", "关系",
                                            "S/A/J/M/I", null)),
                            List.of(new GuideService.LabelInput("SF", "SF", true, "proposition", "个别事实判断"),
                                    new GuideService.LabelInput("GF", "GF", true, "proposition", "一般事实判断"),
                                    new GuideService.LabelInput("SM", "SM", true, "proposition", "个别规范判断"),
                                    new GuideService.LabelInput("SM-C", "SM", true, "proposition", "合同"),
                                    new GuideService.LabelInput("GM-L", "GM", true, "proposition", "法律条文"),
                                    new GuideService.LabelInput("GM-I", "GM", true, "proposition", "法律解释"),
                                    new GuideService.LabelInput("IS", "IS", false, "scope", "争议焦点")));
                    return guides.activate(adminId, version.id()).id();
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
