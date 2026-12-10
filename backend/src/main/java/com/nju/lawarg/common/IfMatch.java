package com.nju.lawarg.common;

/**
 * If-Match 修订号解析。缺失返回 400 MISSING_IF_MATCH；格式非法返回 400 INVALID_IF_MATCH；
 * 与当前修订号不一致由调用方返回 409 STALE_REVISION 并携带 latestRevision。
 */
public final class IfMatch {

    private IfMatch() {
    }

    public static long parse(String header) {
        if (header == null || header.isBlank()) {
            throw ApiException.invalid(ErrorCodes.MISSING_IF_MATCH, "写请求必须携带 If-Match 修订号");
        }
        String value = header.trim();
        if (value.startsWith("W/")) {
            value = value.substring(2);
        }
        value = value.replace("\"", "").trim();
        try {
            long revision = Long.parseLong(value);
            if (revision < 0) {
                throw new NumberFormatException("negative");
            }
            return revision;
        } catch (NumberFormatException e) {
            throw ApiException.invalid(ErrorCodes.INVALID_IF_MATCH, "If-Match 必须是整数修订号");
        }
    }
}
