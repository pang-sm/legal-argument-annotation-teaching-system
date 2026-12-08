package com.nju.lawarg.common;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> handleApi(ApiException ex, HttpServletRequest request) {
        return ResponseEntity.status(ex.status())
                .body(body(ex.code(), ex.getMessage(), requestId(request), ex.details(), ex.latestRevision()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex,
                                                                HttpServletRequest request) {
        List<Map<String, Object>> details = ex.getBindingResult().getFieldErrors().stream()
                .map(f -> Map.<String, Object>of("path", f.getField(), "message",
                        f.getDefaultMessage() == null ? "字段非法" : f.getDefaultMessage()))
                .toList();
        return ResponseEntity.badRequest()
                .body(body("VALIDATION_FAILED", "请求字段校验未通过", requestId(request), details, null));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(HttpMessageNotReadableException ex,
                                                                HttpServletRequest request) {
        return ResponseEntity.badRequest()
                .body(body("MALFORMED_BODY", "请求体格式非法", requestId(request), List.of(), null));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Map<String, Object>> handleMissing(MissingServletRequestParameterException ex,
                                                             HttpServletRequest request) {
        return ResponseEntity.badRequest()
                .body(body("MISSING_PARAMETER", "缺少参数: " + ex.getParameterName(),
                        requestId(request), List.of(), null));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleTooLarge(MaxUploadSizeExceededException ex,
                                                              HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(body("PAYLOAD_TOO_LARGE", "上传文件超过大小上限", requestId(request), List.of(), null));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegal(IllegalArgumentException ex,
                                                             HttpServletRequest request) {
        return ResponseEntity.badRequest()
                .body(body("INVALID_ARGUMENT", ex.getMessage(), requestId(request), List.of(), null));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleOther(Exception ex, HttpServletRequest request) {
        String requestId = requestId(request);
        log.error("未处理异常 requestId={}", requestId, ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(body("INTERNAL_ERROR", "服务器内部错误", requestId, List.of(), null));
    }

    private static String requestId(HttpServletRequest request) {
        Object rid = request.getAttribute("requestId");
        return rid == null ? "unknown" : rid.toString();
    }

    private static Map<String, Object> body(String code, String message, String requestId,
                                            List<Map<String, Object>> details, Long latestRevision) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("message", message);
        body.put("requestId", requestId);
        body.put("details", details);
        if (latestRevision != null) {
            body.put("latestRevision", latestRevision);
        }
        return body;
    }
}
