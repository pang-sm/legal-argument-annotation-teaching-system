package com.nju.lawarg.support;

import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

/** 以真实 HTTP 调用驱动 API 测试，手工维护会话 Cookie 与 CSRF 令牌。 */
public class TestApi {

    public record Session(String cookie, String csrf, String userId, String loginName) {
    }

    private final TestRestTemplate rest;

    public TestApi(TestRestTemplate rest) {
        this.rest = rest;
    }

    public ResponseEntity<Map> register(String login, String displayName, String password) {
        var requestHeaders = headers(null, false);
        requestHeaders.set("Idempotency-Key", java.util.UUID.randomUUID().toString());
        return rest.postForEntity("/api/v1/auth/register", new HttpEntity<>(
                Map.of("loginName", login, "displayName", displayName, "password", password), requestHeaders), Map.class);
    }

    @SuppressWarnings("unchecked")
    public Session login(String login, String password) {
        ResponseEntity<Map> response = rest.postForEntity("/api/v1/auth/login",
                Map.of("loginName", login, "password", password), Map.class);
        if (!response.getStatusCode().is2xxSuccessful()) {
            throw new IllegalStateException("登录失败: " + response.getStatusCode() + " " + response.getBody());
        }
        List<String> cookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        if (cookies == null || cookies.isEmpty()) {
            throw new IllegalStateException("登录未返回会话 Cookie");
        }
        String cookie = cookies.get(0).split(";")[0];
        Map<String, Object> body = response.getBody();
        return new Session(cookie, String.valueOf(body.get("csrfToken")),
                String.valueOf(body.get("userId")), String.valueOf(body.get("loginName")));
    }

    public <T> ResponseEntity<T> get(Session session, String path, Class<T> type) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(session, false)), type);
    }

    public <T> ResponseEntity<T> post(Session session, String path, Object body, Class<T> type) {
        var headers = headers(session, true);
        if (path.equals("/api/v1/tasks") || path.matches("/api/v1/documents/[^/]+/scopes")) {
            headers.set("Idempotency-Key", java.util.UUID.randomUUID().toString());
            if (path.endsWith("/scopes")) headers.setIfMatch("\"1\"");
        }
        if (path.matches("/api/v1/tasks/[^/]+/exports")) {
            headers.set("Idempotency-Key", java.util.UUID.randomUUID().toString());
        }
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), type);
    }

    public <T> ResponseEntity<T> postWrite(Session session, String path, Object body, Long revision, Class<T> type) {
        return postWrite(session, path, body, revision, java.util.UUID.randomUUID(), type);
    }

    public <T> ResponseEntity<T> postWrite(Session session, String path, Object body, Long revision,
                                          java.util.UUID operation, Class<T> type) {
        var headers = headers(session, true);
        headers.set("Idempotency-Key", operation.toString());
        if (revision != null) headers.setIfMatch("\"" + revision + "\"");
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), type);
    }

    public <T> ResponseEntity<T> put(Session session, String path, Object body, Long ifMatch, Class<T> type) {
        HttpHeaders headers = headers(session, true);
        if (ifMatch != null) {
            if (ifMatch == 0 && (path.endsWith("/segmentation-proposals/me") || path.endsWith("/drafts/me") || path.endsWith("/attempts/me"))) {
                headers.setIfNoneMatch("*");
            }
            else headers.setIfMatch("\"" + ifMatch + "\"");
        }
        return rest.exchange(path, HttpMethod.PUT, new HttpEntity<>(body, headers), type);
    }

    public <T> ResponseEntity<T> patch(Session session, String path, Object body, Class<T> type) {
        return rest.exchange(path, HttpMethod.PATCH, new HttpEntity<>(body, headers(session, true)), type);
    }

    public <T> ResponseEntity<T> postNoCsrf(Session session, String path, Object body, Class<T> type) {
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers(session, false)), type);
    }

    public HttpHeaders headers(Session session, boolean withCsrf) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (session != null) {
            headers.set(HttpHeaders.COOKIE, session.cookie());
            if (withCsrf) {
                headers.set("X-XSRF-TOKEN", session.csrf());
            }
        }
        return headers;
    }
}
