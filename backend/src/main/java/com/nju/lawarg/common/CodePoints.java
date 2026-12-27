package com.nju.lawarg.common;

/**
 * 全系统文本偏移的唯一口径：Unicode 码点下标，区间左闭右开 [startCp, endCp)。
 *
 * <p>Java 的 String 与浏览器 DOM 使用 UTF-16 代码单元，补充平面字符（如 emoji、
 * 扩展 B 区汉字）占两个代码单元。适配层必须显式换算，否则选区与片段边界会错位。
 * 本类只做换算与截取，不修改原文。</p>
 */
public final class CodePoints {

    private CodePoints() {
    }

    /** 必填文字不能只含换行、Unicode 空格（包括不换行空格）或 BOM。保留有内容的原文。 */
    public static boolean isBlank(String text) {
        return text == null || text.codePoints().allMatch(cp ->
                Character.isWhitespace(cp) || Character.isSpaceChar(cp) || cp == 0xfeff);
    }

    public static int length(String text) {
        return text.codePointCount(0, text.length());
    }

    /** UTF-16 代码单元下标 → 码点下标。 */
    public static int toCp(String text, int utf16Index) {
        if (utf16Index < 0 || utf16Index > text.length()) {
            throw new IllegalArgumentException("UTF-16 下标越界: " + utf16Index);
        }
        return text.codePointCount(0, utf16Index);
    }

    /** 码点下标 → UTF-16 代码单元下标。 */
    public static int toUtf16(String text, int cpIndex) {
        if (cpIndex < 0) {
            throw new IllegalArgumentException("码点下标越界: " + cpIndex);
        }
        int total = length(text);
        if (cpIndex > total) {
            throw new IllegalArgumentException("码点下标越界: " + cpIndex + " > " + total);
        }
        if (cpIndex == total) {
            return text.length();
        }
        return text.offsetByCodePoints(0, cpIndex);
    }

    /** 按码点区间截取文本。 */
    public static String substring(String text, int startCp, int endCp) {
        if (startCp < 0 || endCp < startCp) {
            throw new IllegalArgumentException("码点区间非法: [" + startCp + "," + endCp + ")");
        }
        int from = toUtf16(text, startCp);
        int to = toUtf16(text, endCp);
        return text.substring(from, to);
    }

    /** 把相对于理由范围的偏移换算为在整篇冻结正文中的绝对偏移。 */
    public static int absolute(int scopeStartCp, int relativeCp) {
        return scopeStartCp + relativeCp;
    }

    /** 去除行尾空白并统一换行为 \n，返回规范化文本。冻结前调用一次。 */
    public static String normalizeNewlines(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }
}
