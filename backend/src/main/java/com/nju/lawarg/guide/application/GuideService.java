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
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 指南登记、启用与只读规则集。
 * 已开始任务继续引用原版本；启用新版本只影响后续选择。
 */
@Service
public class GuideService {

    public record SectionInput(String sectionKey, String title, String body, String exampleRef) {
    }

    public record LabelInput(String code, String baseType, boolean proposition,
                             String sectionKey, String definition) {
    }

    private final GuideRepository repository;
    private final com.nju.lawarg.common.AuditLog auditLog;
    private final Map<UUID, GuideRuleSet> cache = new ConcurrentHashMap<>();

    public GuideService(GuideRepository repository,
                               com.nju.lawarg.common.AuditLog auditLog) {
        this.repository = repository;
        this.auditLog = auditLog;
    }

    public GuideRuleSet ruleSet(UUID versionId) {
        return cache.computeIfAbsent(versionId, id -> {
            GuideVersion version = repository.findVersion(id)
                    .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.GUIDE_NOT_AVAILABLE,
                            "指南版本不存在，不能按“最新版本”回退"));
            return new GuideRuleSet(version, repository.entries(id), repository.labels(id));
        });
    }

    public GuideRuleSet activeRuleSet() {
        GuideVersion active = repository.findActive()
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.GUIDE_NOT_AVAILABLE, "尚无已启用指南版本"));
        return ruleSet(active.id());
    }

    public List<GuideVersion> listVersions() {
        return repository.listVersions();
    }

    public GuideVersion getVersion(UUID id) {
        return repository.findVersion(id)
                .orElseThrow(() -> ApiException.notFound("指南版本不存在"));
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
        GuideVersion version = getVersion(versionId);
        if (version.active()) {
            return version;
        }
        if (repository.countEntries(versionId) == 0 || repository.countLabels(versionId) == 0) {
            throw ApiException.unprocessable(ErrorCodes.GUIDE_INCOMPLETE, "指南缺少章节或标签字典，不能启用");
        }
        repository.activate(versionId, adminId);
        cache.clear();
        auditLog.record(adminId, "GUIDE_ACTIVATED", "GUIDE_VERSION", versionId, null,
                java.util.Map.of("versionCode", version.versionCode()));
        return getVersion(versionId);
    }
}
