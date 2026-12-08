package com.nju.lawarg.task.application;

import com.nju.lawarg.common.CodePoints;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 裁判理由范围候选识别。自动识别只提供候选，不能替代创建者确认。
 * 所有返回值均为 Unicode 码点偏移，左闭右开。
 */
@Component
public class ReasonRangeDetector {

    public record Candidate(int startCp, int endCp, String basis, List<String> warnings) {
    }

    private static final String[] ORDINARY_START = {"本院认为", "本院经审理认为", "本院经审查认为"};
    private static final String[] ORDINARY_END = {"判决如下", "裁定如下", "调解如下"};

    public Candidate detect(String documentType, String text) {
        if ("ORDINARY".equals(documentType)) {
            return ordinary(text);
        }
        return guidingOrReference(text);
    }

    private Candidate ordinary(String text) {
        List<String> warnings = new ArrayList<>();
        int start = firstIndexOf(text, ORDINARY_START);
        if (start < 0) {
            warnings.add("未找到“本院认为”，请人工指定裁判理由起始位置");
            start = 0;
        }
        int endMarker = firstIndexOf(text, ORDINARY_END);
        int end;
        if (endMarker < 0) {
            warnings.add("未找到“判决如下/裁定如下”，请人工指定结束位置");
            end = text.length();
        } else {
            end = sentenceStart(text, endMarker);
        }
        return toCandidate(text, start, end, "普通裁判文书：本院认为之后至判决如下所在句之前", warnings);
    }

    private Candidate guidingOrReference(String text) {
        List<String> warnings = new ArrayList<>();
        int marker = text.indexOf("裁判理由");
        int start;
        if (marker < 0) {
            warnings.add("未找到“裁判理由”标题，请人工指定起始位置");
            start = 0;
        } else {
            int lineEnd = text.indexOf('\n', marker);
            start = lineEnd < 0 ? text.length() : lineEnd + 1;
        }
        String[] endMarkers = {"裁判要旨", "关联索引", "裁判结果", "相关法条", "基本案情", "关键词"};
        int end = text.length();
        for (String m : endMarkers) {
            int idx = text.indexOf(m, start);
            if (idx >= 0) {
                end = Math.min(end, lineStart(text, idx));
            }
        }
        if (end <= start) {
            warnings.add("结束边界识别失败，已使用全文，请人工确认");
            end = text.length();
        }
        if (end < text.length()) {
            warnings.add("结束边界取自后续标题之前，请人工确认");
        }
        return toCandidate(text, start, end, "指导性/参考案例：裁判理由部分", warnings);
    }

    private Candidate toCandidate(String text, int startUtf16, int endUtf16, String basis,
                                  List<String> warnings) {
        int start = CodePoints.toCp(text, Math.max(0, Math.min(startUtf16, text.length())));
        int end = CodePoints.toCp(text, Math.max(0, Math.min(endUtf16, text.length())));
        if (end <= start) {
            warnings.add("候选范围为空，已回退为全文，请人工确认");
            start = 0;
            end = CodePoints.length(text);
        }
        // 去掉首尾空白，但保持内部原样
        String slice = CodePoints.substring(text, start, end);
        int leading = 0;
        while (leading < slice.length() && Character.isWhitespace(slice.charAt(leading))) {
            leading++;
        }
        int trailing = slice.length();
        while (trailing > leading && Character.isWhitespace(slice.charAt(trailing - 1))) {
            trailing--;
        }
        int newStart = start + CodePoints.toCp(slice, leading);
        int newEnd = start + CodePoints.toCp(slice, trailing);
        return new Candidate(newStart, newEnd, basis, warnings);
    }

    private static int firstIndexOf(String text, String[] needles) {
        List<Integer> found = new ArrayList<>();
        for (String n : needles) {
            int idx = text.indexOf(n);
            if (idx >= 0) {
                found.add(idx);
            }
        }
        return found.stream().min(Comparator.naturalOrder()).orElse(-1);
    }

    /** 返回包含 index 的句子起点。 */
    private static int sentenceStart(String text, int index) {
        for (int i = index - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '；' || c == '\n') {
                return i + 1;
            }
        }
        return 0;
    }

    private static int lineStart(String text, int index) {
        int i = text.lastIndexOf('\n', index - 1);
        return i < 0 ? 0 : i + 1;
    }
}
