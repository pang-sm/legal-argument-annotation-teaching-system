package com.nju.lawarg.guide.application;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.guide.domain.GuideEntry;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import com.nju.lawarg.guide.domain.GuideVersion;
import com.nju.lawarg.guide.domain.LabelDefinition;
import com.nju.lawarg.guide.infrastructure.GuideRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;

/**
 * 指南登记、启用与只读规则集。
 * 已开始任务继续引用原版本；启用新版本只影响后续选择。
 */
@Service
public class GuideService {

    // 现行字典的叶代码与基础类（seed/guide-v1.2.json，§4.1—4.2）。
    // 仅校验可执行的结构完整性，不判断章节文字的法律实质是否充分。
    private static final Map<String, String> LABEL_BASES = Map.ofEntries(
            Map.entry("IS", "IS"), Map.entry("AS", "AS"), Map.entry("SS", "SS"),
            Map.entry("JG", "JG"), Map.entry("JD", "JD"), Map.entry("Non-O", "NON_O"),
            Map.entry("SF", "SF"), Map.entry("GF", "GF"), Map.entry("SM", "SM"),
            Map.entry("SM-C", "SM"), Map.entry("GM-L", "GM"), Map.entry("GM-I", "GM"),
            Map.entry("GM-U", "GM"), Map.entry("GM-M", "GM"), Map.entry("GM-O", "GM"));
    private static final Set<String> PROPOSITION_BASES = Set.of("SF", "GF", "SM", "GM");
    private static final Set<String> REQUIRED_SECTIONS = Set.of("scope", "granularity", "proposition", "relations");

    public record SectionInput(String sectionKey, String title, String body, String exampleRef) {
    }

    public record LabelInput(String code, String baseType, boolean proposition,
                             String sectionKey, String definition) {
    }

    private final GuideRepository repository;
    private final com.nju.lawarg.common.AuditLog auditLog;

    public GuideService(GuideRepository repository,
                               com.nju.lawarg.common.AuditLog auditLog) {
        this.repository = repository;
        this.auditLog = auditLog;
    }

    public GuideRuleSet ruleSet(UUID versionId) {
        GuideVersion version = repository.findVersion(versionId)
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.GUIDE_NOT_AVAILABLE,
                        "指南版本不存在，不能按“最新版本”回退"));
        return rulesFor(version);
    }

    /** Public guide queries retain published history while keeping unapproved drafts private. */
    public GuideRuleSet readRuleSet(UUID versionId, boolean canReadDraft) {
        GuideVersion version = getVersion(versionId);
        if (!canReadDraft && "DRAFT".equals(version.state())) {
            throw ApiException.notFound("指南版本不存在或不可访问");
        }
        return rulesFor(version);
    }

    private GuideRuleSet rulesFor(GuideVersion version) {
        return new GuideRuleSet(version, repository.entries(version.id()), repository.labels(version.id()));
    }

    public GuideRuleSet activeRuleSet() {
        GuideVersion active = repository.findActive()
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.GUIDE_NOT_AVAILABLE, "尚无已启用指南版本"));
        return rulesFor(active);
    }

    public List<GuideVersion> listVersions() {
        return repository.listVersions();
    }

    public GuideVersion getVersion(UUID id) {
        return repository.findVersion(id)
                .orElseThrow(() -> ApiException.notFound("指南版本不存在"));
    }

    /** 新正式任务必须使用当前启用且完整的指南；历史任务仍调用 ruleSet 读取原版。 */
    public GuideRuleSet requireActiveRuleSet(UUID id) {
        repository.shareActivationLock();
        GuideVersion version = getVersion(id);
        if (!version.active()) {
            throw ApiException.unprocessable(ErrorCodes.GUIDE_NOT_AVAILABLE, "新正式任务必须使用已启用指南版本");
        }
        validateStored(version.id(), true);
        return rulesFor(version);
    }

    @Transactional
    public GuideVersion register(UUID adminId, String versionCode, String sourceText,
                                 List<SectionInput> sections, List<LabelInput> labels) {
        if (versionCode == null || versionCode.isBlank()) {
            throw ApiException.invalid(ErrorCodes.INVALID_GUIDE_CODE, "版次编号不能为空");
        }
        String sourceHash = Hashes.sha256(sourceText == null ? "" : sourceText);
        repository.findByCodeAndHash(versionCode.trim(), sourceHash).ifPresent(v -> {
            throw ApiException.conflict(ErrorCodes.GUIDE_VERSION_EXISTS, "相同版次与来源的指南已登记");
        });
        if (sections == null || sections.isEmpty()) {
            throw ApiException.unprocessable(ErrorCodes.GUIDE_INCOMPLETE, "指南版本至少需要一个章节");
        }
        if (labels == null || labels.isEmpty()) {
            throw ApiException.unprocessable(ErrorCodes.GUIDE_INCOMPLETE, "指南版本需要标签字典");
        }
        validateStructure(sections, labels, false);
        UUID versionId = UUID.randomUUID();
        GuideVersion version = new GuideVersion(versionId, versionCode.trim(), null, sourceHash,
                "DRAFT", null, null, Instant.now());
        repository.insertVersion(version);
        int ordinal = 0;
        for (SectionInput s : sections) {
            if (s.sectionKey() == null || s.sectionKey().isBlank() || s.body() == null) {
                throw ApiException.unprocessable(ErrorCodes.GUIDE_SECTION_INVALID, "章节键与正文不能为空");
            }
            repository.insertEntry(new GuideEntry(UUID.randomUUID(), versionId, s.sectionKey(),
                    s.title() == null ? s.sectionKey() : s.title(), s.body(), s.exampleRef(), ordinal++));
        }
        for (LabelInput l : labels) {
            repository.insertLabel(new LabelDefinition(UUID.randomUUID(), versionId, l.code(),
                    l.baseType(), l.proposition(), l.sectionKey(), l.definition()));
        }
        return version;
    }

    /** 启用新版本：校验完整性；失败时上一有效版本保持不变。 */
    @Transactional
    public GuideVersion activate(UUID adminId, UUID versionId) {
        repository.lockActivation();
        GuideVersion version = getVersion(versionId);
        if (!Set.of("DRAFT", "ACTIVE", "RETIRED").contains(version.state())) {
            throw ApiException.unprocessable(ErrorCodes.GUIDE_NOT_AVAILABLE, "指南版本状态不允许启用");
        }
        validateStored(versionId, true);
        if (version.active()) {
            return version;
        }
        repository.activate(versionId, adminId);
        auditLog.record(adminId, "GUIDE_ACTIVATED", "GUIDE_VERSION", versionId, null,
                java.util.Map.of("versionCode", version.versionCode()));
        return getVersion(versionId);
    }

    private void validateStored(UUID versionId, boolean complete) {
        validateStructure(repository.entries(versionId).stream()
                        .map(e -> new SectionInput(e.sectionKey(), e.title(), e.body(), e.exampleRef())).toList(),
                repository.labels(versionId).stream()
                        .map(l -> new LabelInput(l.code(), l.baseType(), l.proposition(), l.sectionKey(), l.definition())).toList(),
                complete);
    }

    private void validateStructure(List<SectionInput> sections, List<LabelInput> labels, boolean complete) {
        Set<String> sectionKeys = new HashSet<>();
        for (SectionInput section : sections) {
            if (section == null || section.sectionKey() == null || section.sectionKey().isBlank()
                    || section.body() == null || section.body().isBlank()
                    || !sectionKeys.add(section.sectionKey())) {
                throw ApiException.unprocessable(ErrorCodes.GUIDE_SECTION_INVALID, "章节键重复、为空或正文为空");
            }
        }
        Set<String> codes = new HashSet<>();
        for (LabelInput label : labels) {
            String base = label == null || label.code() == null ? null : LABEL_BASES.get(label.code());
            if (base == null || !base.equals(label.baseType())
                    || label.proposition() != PROPOSITION_BASES.contains(base)
                    || !codes.add(label.code()) || !sectionKeys.contains(label.sectionKey())
                    || label.definition() == null || label.definition().isBlank()) {
                throw ApiException.unprocessable(ErrorCodes.GUIDE_INCOMPLETE, "标签代码重复、非法，或基础类、命题属性、章节引用及定义不完整");
            }
        }
        if (complete && (!sectionKeys.containsAll(REQUIRED_SECTIONS) || !codes.containsAll(LABEL_BASES.keySet()))) {
            throw ApiException.unprocessable(ErrorCodes.GUIDE_INCOMPLETE, "指南缺少范围、颗粒度、命题或关系章节，或现行字典必备类别");
        }
    }

}
