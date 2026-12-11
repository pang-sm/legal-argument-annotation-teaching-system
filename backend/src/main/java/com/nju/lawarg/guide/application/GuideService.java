package com.nju.lawarg.guide.application;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.AuditLog;
import com.nju.lawarg.common.ErrorCodes;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.common.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.core.io.ClassPathResource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.common.port.FileStore;
import com.nju.lawarg.common.port.TextDocumentParser;
import com.nju.lawarg.guide.domain.GuideEntry;
import com.nju.lawarg.guide.domain.GuideRelationRule;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import com.nju.lawarg.guide.domain.GuideVersion;
import com.nju.lawarg.guide.domain.LabelDefinition;
import com.nju.lawarg.guide.infrastructure.GuideRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class GuideService {
    private static final Map<String, String> LABEL_BASES = Map.ofEntries(
            Map.entry("IS", "IS"), Map.entry("AS", "AS"), Map.entry("SS", "SS"),
            Map.entry("JG", "JG"), Map.entry("JD", "JD"), Map.entry("Non-O", "NON_O"),
            Map.entry("SF", "SF"), Map.entry("GF", "GF"), Map.entry("SM", "SM"),
            Map.entry("SM-C", "SM"), Map.entry("GM-L", "GM"), Map.entry("GM-I", "GM"),
            Map.entry("GM-U", "GM"), Map.entry("GM-M", "GM"), Map.entry("GM-O", "GM"));
    private static final Set<String> PROPOSITION_BASES = Set.of("SF", "GF", "SM", "GM");
    private static final Set<String> LEGACY_SECTIONS = Set.of("scope", "granularity", "proposition", "relations");
    private static final Set<String> REQUIRED_SECTIONS = Set.of("scope", "granularity", "non-proposition",
            "proposition", "relations", "relation-rules", "nesting", "diagram", "demo-case");
    private static final Set<String> ORDERED_RELATIONS = Set.of("S", "M", "A");
    private static final Set<String> ALL_RELATIONS = Set.of("S", "A", "J", "M", "I");
    private static final Map<String, String> MEDIA_TYPES = Map.of(
            "txt", "text/plain",
            "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "pdf", "application/pdf");
    private static final int MAX_PREVIEW_CHARS = 60_000;
    private static final Pattern VERSION_IN_SOURCE = Pattern.compile(
            "(?i)(?:\\bv|版本\\s*)\\s*(\\d+\\.\\d+(?:\\.\\d+)?)");

    public record SectionInput(String sectionKey, String title, String body, String exampleRef) {
    }

    public record LabelInput(String code, String baseType, boolean proposition,
                             String sectionKey, String definition) {
    }

    public record GuideInput(String versionCode, String previewHash, boolean confirmed,
                             List<SectionInput> sections, List<LabelInput> labels,
                             List<GuideRelationRule> relationRules) {
    }

    public record Preview(String originalName, String mediaType, String sourceHash, long byteSize,
                          String suggestedVersion, String text, boolean truncated, String parseNote,
                          List<String> warnings) {
    }

    public record ImportTemplate(JsonNode sections, JsonNode labels, List<GuideRelationRule> relationRules) {
    }

    public ImportTemplate importTemplate() {
        try {
            var seed = Json.readTree(new ClassPathResource("seed/guide-v1.2.json")
                    .getContentAsString(StandardCharsets.UTF_8));
            return new ImportTemplate(seed.path("sections"), seed.path("labels"), List.of(
                    new GuideRelationRule("S", true, 2, 2, "支持者为另一命题提供成立的理由。"),
                    new GuideRelationRule("A", true, 2, 2, "反对者否定另一命题或支持关系。"),
                    new GuideRelationRule("M", true, 2, 2, "个别判断匹配一般判断。"),
                    new GuideRelationRule("J", false, 2, null, "多个不同成员共同构成必要的合取。"),
                    new GuideRelationRule("I", false, 2, null, "不同命题语义同一，后续引用以最大序号代表。")));
        } catch (IOException e) {
            throw new IllegalStateException("无法读取指南结构模板", e);
        }
    }

    public record Source(FileStore.StoredFile metadata, byte[] bytes) {
    }

    private record Upload(byte[] bytes, String name, String mediaType, String sha256) {
    }

    private final GuideRepository repository;
    private final AuditLog auditLog;
    private final FileStore fileStore;
    private final List<TextDocumentParser> parsers;
    private final OperationReceipts receipts;

    public GuideService(GuideRepository repository, AuditLog auditLog, FileStore fileStore,
                        List<TextDocumentParser> parsers, OperationReceipts receipts) {
        this.repository = repository;
        this.auditLog = auditLog;
        this.fileStore = fileStore;
        this.parsers = parsers;
        this.receipts = receipts;
    }

    public GuideRuleSet ruleSet(UUID versionId) {
        GuideVersion version = repository.findVersion(versionId)
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.GUIDE_NOT_AVAILABLE,
                        "指南版本不存在，不能按“最新版本”回退"));
        return rulesFor(version);
    }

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
        return rulesFor(repository.findActive()
                .orElseThrow(() -> ApiException.unprocessable(ErrorCodes.GUIDE_NOT_AVAILABLE, "尚无已启用指南版本")));
    }

    public List<GuideVersion> listVersions() {
        return repository.listVersions();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<GuideVersion> pageVersions(String code, String state, boolean drafts, PageRequest page) {
        String exactCode = code == null ? null : versionCode(code);
        String normalizedState = state == null ? null : state.trim().toUpperCase(Locale.ROOT);
        if (normalizedState != null && !Set.of("DRAFT", "ACTIVE", "ARCHIVED").contains(normalizedState)) {
            throw ApiException.unprocessable("INVALID_GUIDE_STATE", "指南状态无效");
        }
        return repository.page(exactCode, normalizedState, drafts, page);
    }

    public UUID activeVersionId() {
        return repository.findActive().map(GuideVersion::id).orElse(null);
    }

    public GuideVersion getVersion(UUID id) {
        return repository.findVersion(id).orElseThrow(() -> ApiException.notFound("指南版本不存在"));
    }

    public List<GuideRelationRule> relationRules(UUID id) {
        return repository.relationRules(id);
    }

    public String sourceName(GuideVersion version) {
        return version.sourceFileId() == null ? null : fileStore.meta(version.sourceFileId()).originalName();
    }

    public Source source(UUID id) {
        GuideVersion version = getVersion(id);
        if (version.sourceFileId() == null) {
            throw ApiException.notFound("该历史版没有留存源文件");
        }
        return new Source(fileStore.meta(version.sourceFileId()), fileStore.load(version.sourceFileId()));
    }

    /** 新建正式任务必须绑定当前有效版本。历史任务继续读取已绑定的版本。 */
    public GuideRuleSet requireActiveRuleSet(UUID id) {
        repository.shareActivationLock();
        GuideVersion version = getVersion(id);
        if (!version.active()) {
            throw ApiException.unprocessable(ErrorCodes.GUIDE_NOT_AVAILABLE, "新正式任务必须使用已启用指南版本");
        }
        validateStored(version);
        return rulesFor(version);
    }

    public Preview preview(byte[] bytes, String filename) {
        return parse(upload(bytes, filename));
    }

    private Preview parse(Upload upload) {
        TextDocumentParser parser = parsers.stream()
                .filter(candidate -> candidate.supports(upload.name(), upload.mediaType())).findFirst()
                .orElseThrow(() -> unreadable("指南文件格式无法识别"));
        TextDocumentParser.ParsedText result;
        try {
            result = parser.parse(upload.bytes(), upload.name());
        } catch (ApiException e) {
            throw unreadable("指南文件无法读取或缺少文本层");
        }
        String text = result.text();
        if (text.isBlank() || text.codePoints().anyMatch(cp -> Character.isISOControl(cp) && !Character.isWhitespace(cp))) {
            throw unreadable("指南文件缺少可读正文或含无效控制字符");
        }
        boolean truncated = text.length() > MAX_PREVIEW_CHARS;
        if (truncated) {
            int end = Character.isHighSurrogate(text.charAt(MAX_PREVIEW_CHARS - 1))
                    ? MAX_PREVIEW_CHARS - 1 : MAX_PREVIEW_CHARS;
            text = text.substring(0, end);
        }
        var version = VERSION_IN_SOURCE.matcher(upload.name() + "\n" + text);
        String suggested = version.find() ? "v" + version.group(1) : null;
        return new Preview(upload.name(), upload.mediaType(), upload.sha256(), upload.bytes().length,
                suggested, text, truncated, result.parseNote(), result.warnings());
    }

    @Transactional
    public GuideVersion register(UUID admin, GuideInput input, byte[] bytes, String filename, UUID operationId) {
        String code = versionCode(input.versionCode());
        Upload upload = upload(bytes, filename);
        var key = new OperationReceipts.Key(admin, "GUIDE_REGISTER", OperationReceipts.CREATION_SCOPE, operationId);
        String hash = OperationReceipts.requestHash(new Object[] {code, input.previewHash(), input.confirmed(),
                upload.name(), upload.sha256(), input.sections(), input.labels(), input.relationRules()});
        receipts.lock(key);
        return receipts.replay(key, hash, GuideVersion.class).orElseGet(() -> {
            if (!input.confirmed() || !upload.sha256().equals(input.previewHash())) {
                throw unreadable("请重新预览同一份源文件并确认结构化规则");
            }
            validateStructure(input.sections(), input.labels(), REQUIRED_SECTIONS);
            validateRelations(input.relationRules());
            parse(upload);
            repository.lockActivation();
            repository.findByCodeAndHash(code, upload.sha256()).ifPresent(v -> {
                throw ApiException.conflict(ErrorCodes.GUIDE_VERSION_EXISTS, "相同版次与来源的指南已登记");
            });
            var source = fileStore.store(upload.bytes(), upload.name(), upload.mediaType(), admin);
            UUID id = UUID.randomUUID();
            var draft = new GuideVersion(id, code, source.id(), source.sha256(), "DRAFT", null,
                    null, Instant.now());
            repository.insertVersion(draft, input.relationRules());
            int ordinal = 0;
            for (SectionInput section : input.sections()) {
                repository.insertEntry(new GuideEntry(UUID.randomUUID(), id, section.sectionKey(),
                        section.title(), section.body(), section.exampleRef(), ordinal++));
            }
            for (LabelInput label : input.labels()) {
                repository.insertLabel(new LabelDefinition(UUID.randomUUID(), id, label.code(), label.baseType(),
                        label.proposition(), label.sectionKey(), label.definition()));
            }
            GuideVersion saved = getVersion(id);
            receipts.save(key, hash, id, "GUIDE_VERSION", saved);
            return saved;
        });
    }

    @Transactional
    public GuideVersion activate(UUID admin, UUID versionId, long revision, UUID operationId) {
        var key = new OperationReceipts.Key(admin, "GUIDE_ACTIVATE", versionId, operationId);
        String hash = OperationReceipts.requestHash(List.of(revision));
        receipts.lock(key);
        return receipts.replay(key, hash, GuideVersion.class).orElseGet(() -> {
            repository.lockActivation();
            GuideVersion draft = repository.lockVersion(versionId)
                    .orElseThrow(() -> ApiException.notFound("指南版本不存在"));
            if (draft.revision() != revision) {
                throw new ApiException(HttpStatus.PRECONDITION_FAILED, ErrorCodes.STALE_REVISION,
                        "指南版本已变化，请刷新后再操作", draft.revision());
            }
            if (!"DRAFT".equals(draft.state())) {
                throw ApiException.conflict(ErrorCodes.GUIDE_NOT_AVAILABLE, "只能启用待确认的草稿");
            }
            if (draft.sourceFileId() == null) {
                throw unreadable("该草稿没有可核验的源文件，请重新登记");
            }
            validateStored(draft);
            verifySource(draft);
            repository.activate(versionId, admin);
            auditLog.record(admin, "GUIDE_ACTIVATED", "GUIDE_VERSION", versionId, null,
                    Map.of("versionCode", draft.versionCode()));
            GuideVersion result = getVersion(versionId);
            receipts.save(key, hash, result.id(), "GUIDE_VERSION", result);
            return result;
        });
    }

    private void verifySource(GuideVersion guide) {
        byte[] bytes;
        try {
            bytes = fileStore.load(guide.sourceFileId());
        } catch (ApiException | java.io.UncheckedIOException e) {
            throw unreadable("无法读取已登记的指南源文件");
        }
        if (!Hashes.sha256(bytes).equals(guide.sourceHash())) {
            throw unreadable("指南源文件摘要不一致");
        }
    }

    private void validateStored(GuideVersion version) {
        boolean imported = version.sourceFileId() != null;
        validateStructure(repository.entries(version.id()).stream()
                        .map(e -> new SectionInput(e.sectionKey(), e.title(), e.body(), e.exampleRef())).toList(),
                repository.labels(version.id()).stream()
                        .map(l -> new LabelInput(l.code(), l.baseType(), l.proposition(), l.sectionKey(), l.definition())).toList(),
                imported ? REQUIRED_SECTIONS : LEGACY_SECTIONS);
        if (imported) {
            validateRelations(repository.relationRules(version.id()));
        }
    }

    private static void validateStructure(List<SectionInput> sections, List<LabelInput> labels,
                                          Set<String> requiredSections) {
        if (sections == null || labels == null) {
            throw incomplete("指南需要章节与标签字典");
        }
        Set<String> sectionKeys = new HashSet<>();
        for (SectionInput section : sections) {
            if (section == null || invalidText(section.sectionKey()) || section.sectionKey().length() > 64
                    || invalidText(section.title()) || invalidText(section.body())
                    || (section.exampleRef() != null && section.exampleRef().indexOf(0) >= 0)
                    || !sectionKeys.add(section.sectionKey())) {
                throw ApiException.unprocessable(ErrorCodes.GUIDE_SECTION_INVALID, "章节键重复、无效，或标题与正文为空");
            }
        }
        Set<String> codes = new HashSet<>();
        for (LabelInput label : labels) {
            String base = label == null || label.code() == null ? null : LABEL_BASES.get(label.code());
            if (base == null || !base.equals(label.baseType())
                    || label.proposition() != PROPOSITION_BASES.contains(base)
                    || !codes.add(label.code()) || !sectionKeys.contains(label.sectionKey())
                    || invalidText(label.definition())) {
                throw incomplete("标签代码重复、非法，或基础类、命题属性、章节引用及定义不完整");
            }
        }
        if (!sectionKeys.containsAll(requiredSections) || !codes.equals(LABEL_BASES.keySet())) {
            throw incomplete("指南缺少必需章节或现行字典的十五类叶标签");
        }
    }

    private static void validateRelations(List<GuideRelationRule> rules) {
        if (rules == null) {
            throw incomplete("指南需要五种关系规则");
        }
        Set<String> codes = new HashSet<>();
        for (GuideRelationRule rule : rules) {
            if (rule == null || rule.code() == null || !ALL_RELATIONS.contains(rule.code()) || !codes.add(rule.code())
                    || invalidText(rule.definition()) || rule.minimumArguments() != 2
                    || rule.ordered() != ORDERED_RELATIONS.contains(rule.code())
                    || !java.util.Objects.equals(rule.maximumArguments(), rule.ordered() ? 2 : null)) {
                throw incomplete("关系规则的代码、方向、参数或释义无效");
            }
        }
        if (!codes.equals(ALL_RELATIONS)) {
            throw incomplete("必须包含支持、反对、组合、匹配、同一五种关系规则");
        }
    }

    private static Upload upload(byte[] bytes, String path) {
        if (bytes == null || bytes.length == 0) {
            throw unreadable("请选择非空的指南源文件");
        }
        if (path == null || path.isBlank()) {
            throw unreadable("无法识别指南文件名");
        }
        String name = path.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).strip();
        int dot = name.lastIndexOf('.');
        String type = dot < 0 ? null : MEDIA_TYPES.get(name.substring(dot + 1).toLowerCase(Locale.ROOT));
        if (type == null || name.length() > 200 || invalidText(name)
                || name.codePoints().anyMatch(Character::isISOControl)) {
            throw unreadable("指南仅支持 TXT、DOCX 与含文本层的 PDF");
        }
        return new Upload(bytes, name, type, Hashes.sha256(bytes));
    }

    private static String versionCode(String input) {
        String value = input == null ? "" : input.trim();
        if (invalidText(value) || value.length() > 32) {
            throw ApiException.unprocessable(ErrorCodes.INVALID_GUIDE_CODE, "版次编号必须为 1～32 字符");
        }
        return value;
    }

    private static boolean invalidText(String input) {
        return input == null || input.isBlank() || input.indexOf(0) >= 0;
    }

    private static ApiException incomplete(String message) {
        return ApiException.unprocessable(ErrorCodes.GUIDE_INCOMPLETE, message);
    }

    private static ApiException unreadable(String message) {
        return ApiException.unprocessable("GUIDE_SOURCE_UNREADABLE", message);
    }
}
