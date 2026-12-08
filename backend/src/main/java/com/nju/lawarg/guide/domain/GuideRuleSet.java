package com.nju.lawarg.guide.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** 固定版本的只读规则集。任务一旦绑定，后续激活新版本不会改变它。 */
public final class GuideRuleSet {

    private final GuideVersion version;
    private final List<GuideEntry> entries;
    private final Map<String, LabelDefinition> labels;
    private final Map<String, GuideEntry> entriesByKey;

    public GuideRuleSet(GuideVersion version, List<GuideEntry> entries, List<LabelDefinition> labels) {
        this.version = version;
        this.entries = List.copyOf(entries);
        Map<String, LabelDefinition> byCode = new LinkedHashMap<>();
        for (LabelDefinition l : labels) {
            byCode.put(l.code(), l);
        }
        this.labels = Map.copyOf(byCode);
        Map<String, GuideEntry> byKey = new LinkedHashMap<>();
        for (GuideEntry e : entries) {
            byKey.put(e.sectionKey(), e);
        }
        this.entriesByKey = Map.copyOf(byKey);
    }

    public UUID versionId() {
        return version.id();
    }

    public String versionCode() {
        return version.versionCode();
    }

    public GuideVersion version() {
        return version;
    }

    public List<GuideEntry> entries() {
        return entries;
    }

    public List<LabelDefinition> labels() {
        return List.copyOf(labels.values());
    }

    public Optional<LabelDefinition> label(String code) {
        return Optional.ofNullable(labels.get(code));
    }

    public boolean hasLabel(String code) {
        return labels.containsKey(code);
    }

    /** 只有命题类可以作为关系参数。 */
    public boolean isProposition(String code) {
        LabelDefinition def = labels.get(code);
        return def != null && def.proposition();
    }

    public String baseTypeOf(String code) {
        LabelDefinition def = labels.get(code);
        return def == null ? null : def.baseType();
    }

    public Optional<GuideEntry> section(String key) {
        return Optional.ofNullable(entriesByKey.get(key));
    }
}
