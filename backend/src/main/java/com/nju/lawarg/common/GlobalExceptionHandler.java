package com.nju.lawarg.common;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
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
                .body(body(ErrorCodes.VALIDATION_FAILED, "请求字段校验未通过", requestId(request), details, null));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(HttpMessageNotReadableException ex,
                                                                HttpServletRequest request) {
        return ResponseEntity.badRequest()
                .body(body(ErrorCodes.MALFORMED_BODY, "请求体格式非法", requestId(request), List.of(), null));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Map<String, Object>> handleMissing(MissingServletRequestParameterException ex,
                                                             HttpServletRequest request) {
        return ResponseEntity.badRequest()
                .body(body(ErrorCodes.MISSING_PARAMETER, "缺少参数: " + ex.getParameterName(),
                        requestId(request), List.of(), null));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleTooLarge(MaxUploadSizeExceededException ex,
                                                              HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(body(ErrorCodes.PAYLOAD_TOO_LARGE, "上传文件超过大小上限", requestId(request), List.of(), null));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegal(IllegalArgumentException ex,
                                                             HttpServletRequest request) {
        return ResponseEntity.badRequest()
                .body(body(ErrorCodes.INVALID_ARGUMENT, ex.getMessage(), requestId(request), List.of(), null));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> handleMethod(HttpRequestMethodNotSupportedException ex,
                                                            HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).headers(ex.getHeaders())
                .body(body("METHOD_NOT_ALLOWED", "不支持该请求方法", requestId(request), List.of(), null));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleOther(Exception ex, HttpServletRequest request) {
        String requestId = requestId(request);
        if (ex instanceof org.springframework.web.method.annotation.MethodArgumentTypeMismatchException mismatch) {
            boolean query = mismatch.getParameter() != null
                    && mismatch.getParameter().hasParameterAnnotation(org.springframework.web.bind.annotation.RequestParam.class);
            var status = query ? HttpStatus.UNPROCESSABLE_ENTITY : HttpStatus.BAD_REQUEST;
            return ResponseEntity.status(status).body(body(ErrorCodes.INVALID_ARGUMENT, "请求参数格式非法",
                    requestId, List.of(Map.of("path", mismatch.getName())), null));
        }
        if (ex instanceof org.springframework.dao.DataIntegrityViolationException) {
            log.warn("数据库约束冲突 requestId={}", requestId);
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(body(ErrorCodes.DATABASE_CONFLICT, "请求与当前数据约束冲突，请重新加载后核对", requestId, List.of(), null));
        }
        log.error("未处理异常 requestId={}", requestId, ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(body(ErrorCodes.INTERNAL_ERROR, "服务器内部错误", requestId, List.of(), null));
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
