package com.nju.lawarg.teaching.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.argument.domain.RelationKind;
import com.nju.lawarg.common.Json;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import com.nju.lawarg.teaching.domain.TeachingAttemptPayload;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 只评价已配置且启用的题目；未配置题目不产生分数。
 * 首版采用逐项相等规则：要素比较实际叶标签，关系比较规范键（S/A/M 保序，J/I 按集合）。
 */
@Service
public class AnswerComparator {

    public record ItemOutcome(String itemId, String itemKey, String dimension, String expected,
                              String actual, boolean correct, String difference, String guideRef,
                              String answerStatus) {
    }

    public record Outcome(List<ItemOutcome> items, int comparable, int correct) {
        public boolean hasScore() {
            return comparable > 0;
        }
    }

    public record AnswerItemSpec(String id, String itemKey, String dimension, String expectedValue,
                                 String guideSection, boolean enabled) {
    }

    public Outcome compare(TeachingAttemptPayload attempt, List<AnswerItemSpec> specs) {
        Map<String, String> labels = new HashMap<>();
        for (TeachingAttemptPayload.ElementAnswer e : safe(attempt.elements())) {
            labels.put(e.segmentKey(), e.labelCode());
        }
        Set<String> canonicalKeys = canonicalKeys(attempt).stream().filter(AnswerComparator::flatKey)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        Map<String, Set<String>> membersByKind = new HashMap<>();
        for (String key : canonicalKeys) {
            int open = key.indexOf('(');
            String kind = open < 0 ? key : key.substring(0, open);
            membersByKind.computeIfAbsent(kind, k -> new LinkedHashSet<>())
                    .add(open < 0 ? "" : key.substring(open + 1, key.length() - 1));
        }

        List<ItemOutcome> outcomes = new ArrayList<>();
        int correctCount = 0;
        int comparable = 0;
        for (AnswerItemSpec spec : specs) {
            JsonNode expected = Json.readTree(spec.expectedValue());
            if (!spec.enabled() || !hasExpectedValue(spec.dimension(), expected)) {
                continue;
            }
            comparable++;
            String expectedText = expectedText(spec.dimension(), expected);
            String actualText;
            boolean ok;
            boolean answered;
            String difference;
            switch (spec.dimension()) {
                case "ELEMENT_LABEL" -> {
                    String actual = labels.get(spec.itemKey());
                    answered = actual != null && !actual.isBlank();
                    actualText = answered ? actual : "（未标注）";
                    ok = answered && actual.equals(expected.path("labelCode").asText());
                    difference = ok ? "与标准标注一致" : answered ? "实际类型与标准结果不同" : "此题未作答";
                }
                case "RELATION_KEY", "RELATION_DIRECTION" -> {
                    ok = canonicalKeys.contains(expectedText);
                    List<String> attemptedForTarget = ok ? List.of(expectedText)
                            : matchingAttemptedRelations(expectedText, canonicalKeys);
                    answered = ok || !attemptedForTarget.isEmpty();
                    actualText = ok ? expectedText
                            : !attemptedForTarget.isEmpty() ? String.join("；", attemptedForTarget)
                            : "（未建立该关系）";
                    difference = ok ? "关系结构一致" : answered ? "关系类型或方向不同" : "未建立该题要求的片段关系";
                }
                case "RELATION_MEMBER" -> {
                    String kind = expected.path("kind").asText();
                    Set<String> expectedMembers = splitMembers(expected.path("members").asText(""));
                    Set<String> candidateMembers = membersByKind.getOrDefault(kind, Set.of());
                    String exactMatch = candidateMembers.stream()
                            .filter(members -> splitMembers(members).equals(expectedMembers))
                            .findFirst().orElse(null);
                    ok = exactMatch != null;
                    List<String> overlapping = candidateMembers.stream()
                            .filter(members -> splitMembers(members).stream().anyMatch(expectedMembers::contains))
                            .map(members -> kind + "(" + members + ")")
                            .toList();
                    answered = ok || !overlapping.isEmpty();
                    actualText = ok ? kind + "(" + exactMatch + ")"
                            : !overlapping.isEmpty() ? String.join("；", overlapping)
                            : "（未建立该关系）";
                    difference = ok ? "成员齐备" : answered ? "组合或匹配成员不完整" : "未建立该题要求的片段关系";
                }
                default -> throw new IllegalStateException("未配置比较维度: " + spec.dimension());
            }
            if (ok) {
                correctCount++;
            }
            outcomes.add(new ItemOutcome(spec.id(), spec.itemKey(), spec.dimension(), expectedText,
                    actualText, ok, difference, spec.guideSection(), answered ? "ANSWERED" : "NOT_ANSWERED"));
        }
        return new Outcome(outcomes, comparable, correctCount);
    }

    static boolean hasExpectedValue(String dimension, JsonNode expected) {
        if (dimension == null || expected == null) {
            return false;
        }
        return switch (dimension) {
            case "ELEMENT_LABEL" -> !expected.path("labelCode").asText("").isBlank();
            case "RELATION_KEY", "RELATION_DIRECTION" -> !expected.path("canonicalKey").asText("").isBlank();
            case "RELATION_MEMBER" -> !expected.path("kind").asText("").isBlank()
                    && !expected.path("members").asText("").isBlank();
            default -> false;
        };
    }

    static String unanswerableReason(String itemKey, String dimension, JsonNode expected,
                                     Set<String> segmentKeys, GuideRuleSet guide) {
        if (!hasExpectedValue(dimension, expected)) {
            return "该题没有可用的标准答案或比较维度";
        }
        if ("ELEMENT_LABEL".equals(dimension)) {
            return segmentKeys.contains(itemKey) && guide.hasLabel(expected.path("labelCode").asText())
                    ? null : "要素题必须引用本活动固定片段和绑定指南中的标签";
        }
        String kind;
        String members;
        if ("RELATION_MEMBER".equals(dimension)) {
            kind = expected.path("kind").asText();
            members = expected.path("members").asText();
        } else {
            String key = expected.path("canonicalKey").asText();
            int open = key.indexOf('(');
            if (open != 1 || !key.endsWith(")")) {
                return "关系题须使用平面关系规范键";
            }
            kind = key.substring(0, open);
            members = key.substring(open + 1, key.length() - 1);
        }
        var relationKind = RelationKind.parse(kind).filter(value -> value.name().equals(kind)).orElse(null);
        if (relationKind == null || members.indexOf('(') >= 0 || members.indexOf(')') >= 0) {
            return "关系题仅支持固定片段，不支持子关系或嵌套";
        }
        List<String> parts = List.of(members.split(",", -1));
        if (parts.size() < relationKind.minArgs() || parts.size() > relationKind.maxArgs()
                || new HashSet<>(parts).size() != parts.size()
                || parts.stream().anyMatch(part -> !part.startsWith("P:") || !segmentKeys.contains(part.substring(2)))) {
            return "关系参数必须是本活动中符合关系元数的不同固定片段";
        }
        if (!"RELATION_MEMBER".equals(dimension) && !relationKind.ordered()
                && !parts.equals(parts.stream().sorted().toList())) {
            return "无序关系的规范键须按片段键排序";
        }
        return null;
    }

    private static boolean flatKey(String key) {
        return key.length() > 2 && key.charAt(1) == '(' && key.indexOf('(', 2) < 0 && key.endsWith(")");
    }

    public List<String> matchingAttemptedRelations(String expected, Set<String> keys) {
        int open = expected == null ? -1 : expected.indexOf('(');
        if (open < 0 || !expected.endsWith(")") || keys == null || keys.isEmpty()) {
            return List.of();
        }
        Set<String> target = splitMembers(expected.substring(open + 1, expected.length() - 1));
        if (target.isEmpty()) {
            return List.of();
        }
        return keys.stream()
                .filter(AnswerComparator::flatKey)
                .filter(key -> splitMembers(key.substring(key.indexOf('(') + 1, key.length() - 1)).equals(target))
                .toList();
    }

    static String expectedText(String dimension, JsonNode expected) {
        if ("ELEMENT_LABEL".equals(dimension)) {
            return expected.path("labelCode").asText();
        }
        if (expected.hasNonNull("canonicalKey")) {
            return expected.get("canonicalKey").asText();
        }
        return Json.write(expected);
    }

    private static Set<String> splitMembers(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        int depth = 0, start = 0;
        for (int i = 0; i <= text.length(); i++) {
            char ch = i == text.length() ? ',' : text.charAt(i);
            if (ch == '(') { depth++; }
            if (ch == ')') { depth--; }
            if (ch == ',' && depth == 0) {
                String part = text.substring(start, i).trim();
                if (!part.isEmpty()) { out.add(part); }
                start = i + 1;
            }
        }
        return out;
    }

    public Set<String> canonicalKeys(TeachingAttemptPayload attempt) {
        Map<String, TeachingAttemptPayload.RelationAnswer> byId = new LinkedHashMap<>();
        for (TeachingAttemptPayload.RelationAnswer r : safe(attempt.relationNodes())) {
            byId.put(r.id(), r);
        }
        Set<String> keys = new LinkedHashSet<>();
        for (String root : safe(attempt.roots())) {
            keys.add(keyOf(root, byId, new HashSet<>()));
        }
        for (String id : byId.keySet()) {
            keys.add(keyOf(id, byId, new HashSet<>()));
        }
        return keys;
    }

    private String keyOf(String id, Map<String, TeachingAttemptPayload.RelationAnswer> byId,
                         Set<String> visiting) {
        TeachingAttemptPayload.RelationAnswer node = byId.get(id);
        if (node == null || !visiting.add(id)) {
            return "?";
        }
        List<String> parts = new ArrayList<>();
        for (TeachingAttemptPayload.Arg arg : node.args()) {
            if (arg.relationId() != null && !arg.relationId().isBlank()) {
                parts.add(keyOf(arg.relationId(), byId, visiting));
            } else {
                parts.add("P:" + arg.segmentKey());
            }
        }
        visiting.remove(id);
        var kind = RelationKind.parse(node.kind()).orElse(null);
        if (kind == null) {
            return "?";
        }
        List<String> effective = kind.ordered() ? parts : new ArrayList<>(new TreeSet<>(parts));
        return kind.name() + "(" + String.join(",", effective) + ")";
    }

    /** 把试标载荷转换为可复用的关系校验输入。 */
    public com.nju.lawarg.argument.domain.ArgumentPayload toArgumentPayload(TeachingAttemptPayload attempt) {
        List<com.nju.lawarg.argument.domain.ArgumentPayload.ElementInput> elements = new ArrayList<>();
        for (TeachingAttemptPayload.ElementAnswer e : safe(attempt.elements())) {
            elements.add(new com.nju.lawarg.argument.domain.ArgumentPayload.ElementInput(
                    e.segmentKey(), e.labelCode(), e.propositionText()));
        }
        List<com.nju.lawarg.argument.domain.ArgumentPayload.RelationNodeInput> nodes = new ArrayList<>();
        for (TeachingAttemptPayload.RelationAnswer r : safe(attempt.relationNodes())) {
            List<com.nju.lawarg.argument.domain.ArgumentPayload.ArgInput> args = new ArrayList<>();
            for (TeachingAttemptPayload.Arg a : safe(r.args())) {
                args.add(new com.nju.lawarg.argument.domain.ArgumentPayload.ArgInput(
                        a.segmentKey(), a.relationId()));
            }
            nodes.add(new com.nju.lawarg.argument.domain.ArgumentPayload.RelationNodeInput(
                    r.id(), r.kind(), args));
        }
        return new com.nju.lawarg.argument.domain.ArgumentPayload(
                TeachingAttemptPayload.currentSchemaVersion(), elements, nodes, safe(attempt.roots()));
    }

    private static <T> List<T> safe(List<T> list) {
        return list == null ? List.of() : list;
    }
}
