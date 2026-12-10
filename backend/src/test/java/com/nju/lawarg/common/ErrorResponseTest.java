package com.nju.lawarg.common;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class ErrorResponseTest {
    @Test
    void databaseConflictIsSanitized() {
        var response = new GlobalExceptionHandler().handleOther(
                new org.springframework.dao.DataIntegrityViolationException("secret SQL customer text"), new MockHttpServletRequest());
        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).containsEntry("code", "DATABASE_CONFLICT");
        assertThat(response.getBody().toString()).doesNotContain("secret SQL", "customer text");
    }
    @Test
    void malformedRouteIdReturnsSanitizedClientError() {
        var request = new MockHttpServletRequest();
        request.setAttribute("requestId", "test-request");
        var cause = new MethodArgumentTypeMismatchException("private-text", UUID.class, "id", null,
                new IllegalArgumentException("database-password-not-for-client"));
        var response = new GlobalExceptionHandler().handleOther(cause, request);
        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).containsEntry("code", "INVALID_ARGUMENT").containsEntry("requestId", "test-request");
        assertThat(response.getBody().toString()).doesNotContain("database-password", "private-text");
    }
    @Test
    void revisionConflictKeepsMachineReadableContract() {
        var request = new MockHttpServletRequest();
        request.setAttribute("requestId", "revision-test");
        var response = new GlobalExceptionHandler().handleApi(ApiException.stale("STALE_REVISION", "请重新加载", 9), request);
        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).containsEntry("code", "STALE_REVISION").containsEntry("latestRevision", 9L)
                .containsEntry("requestId", "revision-test");
    }
}
