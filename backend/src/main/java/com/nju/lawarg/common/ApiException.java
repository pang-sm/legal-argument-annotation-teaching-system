package com.nju.lawarg.common;

import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;

/**
 * 业务异常。错误体固定包含 code / message / requestId / details，
 * 版本冲突类错误额外携带 latestRevision（见设计文档 §6.1）。
 * 错误响应不得包含他人草稿、标准答案或文书正文。
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final List<Map<String, Object>> details;
    private final Long latestRevision;

    public ApiException(HttpStatus status, String code, String message) {
        this(status, code, message, List.of(), null);
    }

    public ApiException(HttpStatus status, String code, String message, Long latestRevision) {
        this(status, code, message, List.of(), latestRevision);
    }

    public ApiException(HttpStatus status, String code, String message,
                        List<Map<String, Object>> details, Long latestRevision) {
        super(message);
        this.status = status;
        this.code = code;
        this.details = details == null ? List.of() : List.copyOf(details);
        this.latestRevision = latestRevision;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public List<Map<String, Object>> details() {
        return details;
    }

    public Long latestRevision() {
        return latestRevision;
    }

    // ------------------------------------------------------------ 常用构造

    public static ApiException badRequest(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.BAD_REQUEST, message);
    }

    public static ApiException invalid(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static ApiException unauthorized(String message) {
        return new ApiException(HttpStatus.UNAUTHORIZED, ErrorCodes.UNAUTHENTICATED, message);
    }

    public static ApiException forbidden(String message) {
        return new ApiException(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, message);
    }

    /** 受限资源统一以 404 隐藏，避免通过错误差异探测他人数据。 */
    public static ApiException notFound(String message) {
        return new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND, message);
    }

    public static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }

    public static ApiException stale(String code, String message, long latestRevision) {
        return new ApiException(HttpStatus.CONFLICT, code, message, latestRevision);
    }

    public static ApiException unprocessable(String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
    }

    public static ApiException unprocessable(String code, String message, List<Map<String, Object>> details) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, code, message, details, null);
    }

    public static ApiException unsupportedMedia(String message) {
        return new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, ErrorCodes.UNSUPPORTED_FORMAT, message);
    }

    public static ApiException tooLarge(String message) {
        return new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, ErrorCodes.PAYLOAD_TOO_LARGE, message);
    }
}
