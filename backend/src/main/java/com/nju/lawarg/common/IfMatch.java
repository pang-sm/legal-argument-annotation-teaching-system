package com.nju.lawarg.common;

import org.springframework.http.HttpStatus;

import java.util.function.Supplier;

/** HTTP version preconditions for revisioned resources. */
public final class IfMatch {
    private IfMatch() {}

    public static long parse(String header) {
        return require(header);
    }

    public static long require(String header) {
        if (header == null || header.isBlank()) {
            throw new ApiException(HttpStatus.PRECONDITION_REQUIRED, ErrorCodes.MISSING_IF_MATCH,
                    "写请求必须携带 If-Match 修订号");
        }
        String value = header.trim();
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1);
        }
        try {
            if (!value.matches("[0-9]+")) throw new NumberFormatException();
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw ApiException.invalid(ErrorCodes.INVALID_IF_MATCH, "If-Match 必须是整数修订号");
        }
    }

    public static long draftRevision(String ifMatch, String ifNoneMatch) {
        if (ifNoneMatch == null) return require(ifMatch);
        if (!"*".equals(ifNoneMatch) || ifMatch != null) {
            throw ApiException.badRequest("新建草稿应单独使用 If-None-Match: *");
        }
        return 0;
    }

    public static <T> T precondition(Supplier<T> action) {
        try {
            return action.get();
        } catch (ApiException e) {
            if (ErrorCodes.STALE_REVISION.equals(e.code()) && e.latestRevision() != null) {
                throw new ApiException(HttpStatus.PRECONDITION_FAILED, e.code(), e.getMessage(),
                        e.details(), e.latestRevision());
            }
            throw e;
        }
    }
}
