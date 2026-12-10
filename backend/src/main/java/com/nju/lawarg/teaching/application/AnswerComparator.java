package com.nju.lawarg.teaching.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.common.Json;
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
                              String actual, boolean correct, String difference, String guideRef) {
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
        Set<String> canonicalKeys = canonicalKeys(attempt);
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
            String difference;
            switch (spec.dimension()) {
                case "ELEMENT_LABEL" -> {
                    String actual = labels.get(spec.itemKey());
                    actualText = actual == null ? "（未标注）" : actual;
                    ok = actual != null && actual.equals(expected.path("labelCode").asText());
                    difference = ok ? "与标准标注一致" : "实际类型与标准结果不同";
                }
                case "RELATION_KEY", "RELATION_DIRECTION" -> {
                    ok = canonicalKeys.contains(expectedText);
                    actualText = ok ? expectedText : String.join("；", canonicalKeys);
                    if (actualText.isEmpty()) {
                        actualText = "（未建立该关系）";
                    }
                    difference = ok ? "关系结构一致" : "缺少该关系或方向/参数不同";
                }
                case "RELATION_MEMBER" -> {
                    String kind = expected.path("kind").asText();
                    Set<String> expectedMembers = splitMembers(expected.path("members").asText(""));
                    Set<String> candidateMembers = membersByKind.getOrDefault(kind, Set.of());
                    ok = candidateMembers.stream().anyMatch(members -> splitMembers(members).equals(expectedMembers));
                    actualText = String.join("；", candidateMembers);
                    difference = ok ? "成员齐备" : "组合或匹配成员不完整";
                }
                default -> {
                    actualText = "（未配置比较规则）";
                    ok = false;
                    difference = "该维度尚未配置比较规则，不计入分数";
                }
            }
            if (ok) {
                correctCount++;
            }
            outcomes.add(new ItemOutcome(spec.id(), spec.itemKey(), spec.dimension(), expectedText,
                    actualText, ok, difference, spec.guideSection()));
        }
        return new Outcome(outcomes, comparable, correctCount);
    }

    static boolean hasExpectedValue(String dimension, JsonNode expected) {
        return switch (dimension) {
            case "ELEMENT_LABEL" -> !expected.path("labelCode").asText("").isBlank();
            case "RELATION_KEY", "RELATION_DIRECTION" -> !expected.path("canonicalKey").asText("").isBlank();
            case "RELATION_MEMBER" -> !expected.path("kind").asText("").isBlank()
                    && !expected.path("members").asText("").isBlank();
            default -> false;
        };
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
        List<String> effective = "J".equals(node.kind()) || "I".equals(node.kind())
                ? new ArrayList<>(new TreeSet<>(parts)) : parts;
        visiting.remove(id);
        return node.kind() + "(" + String.join(",", effective) + ")";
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
