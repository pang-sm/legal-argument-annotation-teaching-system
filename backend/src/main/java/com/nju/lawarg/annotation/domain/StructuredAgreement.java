package com.nju.lawarg.annotation.domain;

import com.nju.lawarg.argument.application.RelationKeys;
import com.nju.lawarg.common.port.SnapshotReadPort.SnapshotView;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public enum StructuredAgreement {
    ELEMENT_EXACT_V1("ELEMENT", "segment_label",
            "同一切割中，相同要素标签的片段数 ÷ 两份提交涉及的片段总数",
            "单侧缺失计为不一致；两侧均无片段时无可计算值"),
    RELATION_ROOT_JACCARD_V1("RELATION", "relation_root",
            "两份提交规范化关系根键的交集数 ÷ 并集数，保留有向关系参数顺序和嵌套结构",
            "仅一侧存在的关系根计入并集；两侧均无关系根时无可计算值");

    private final String stage;
    private final String unit;
    private final String formula;
    private final String missing;

    StructuredAgreement(String stage, String unit, String formula, String missing) {
        this.stage = stage;
        this.unit = unit;
        this.formula = formula;
        this.missing = missing;
    }

    public static Optional<StructuredAgreement> parse(String code) {
        if (code == null) return Optional.empty();
        for (var algorithm : values()) {
            if (algorithm.name().equals(code)) return Optional.of(algorithm);
        }
        return Optional.empty();
    }

    public static Optional<StructuredAgreement> forDefinition(MetricDefinition definition) {
        return parse(definition.algorithmCode()).filter(algorithm -> algorithm.stage.equals(definition.stage())
                && algorithm.unit.equals(definition.unit()));
    }

    public MetricDefinition propose(String version) {
        return new MetricDefinition(UUID.randomUUID(), stage, unit, formula, missing, version, "PROPOSED",
                null, null, Instant.now(), name(), null, null, null);
    }

    public record Count(int numerator, int denominator) {
        public BigDecimal value() {
            return denominator == 0 ? null : BigDecimal.valueOf(numerator)
                    .divide(BigDecimal.valueOf(denominator), 12, RoundingMode.HALF_UP);
        }
    }

    public Count count(SnapshotView a, SnapshotView b) {
        if (this == ELEMENT_EXACT_V1) {
            var left = labels(a);
            var right = labels(b);
            Set<String> all = new HashSet<>(left.keySet());
            all.addAll(right.keySet());
            int agree = (int) left.entrySet().stream().filter(e -> e.getValue() != null
                    && e.getValue().equals(right.get(e.getKey()))).count();
            return new Count(agree, all.size());
        }
        var left = roots(a);
        var right = roots(b);
        Set<String> all = new HashSet<>(left);
        all.addAll(right);
        left.retainAll(right);
        return new Count(left.size(), all.size());
    }

    private static Map<String, String> labels(SnapshotView snapshot) {
        Map<String, String> labels = new HashMap<>();
        snapshot.elements().forEach(element -> labels.put(element.segmentId(), element.labelCode()));
        return labels;
    }

    private static Set<String> roots(SnapshotView snapshot) {
        var keys = RelationKeys.of(snapshot).comparison();
        Set<String> roots = new HashSet<>();
        for (String root : snapshot.roots()) roots.add(keys.get(root));
        return roots;
    }
}
