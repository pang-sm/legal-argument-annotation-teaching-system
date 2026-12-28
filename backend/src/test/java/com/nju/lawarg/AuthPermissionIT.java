package com.nju.lawarg;

import com.nju.lawarg.support.AbstractFlowIT;
import com.nju.lawarg.support.TestApi;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AuthPermissionIT extends AbstractFlowIT {

    @Test
    void registerLoginAndMeReturnServerAuthoritativeRoles() {
        String login = uniqueLogin("reg");
        ResponseEntity<Map> registered = api().register(login, "注册用户", DEMO_PASSWORD);
        assertThat(registered.getStatusCode().value()).isEqualTo(201);
        assertThat((List<?>) registered.getBody().get("roles")).isEmpty();

        ResponseEntity<Map> duplicate = api().register(login, "重复", DEMO_PASSWORD);
        assertThat(duplicate.getStatusCode().value()).isEqualTo(409);

        ResponseEntity<Map> wrongPassword = rest.postForEntity("/api/v1/auth/login",
                Map.of("loginName", login, "password", "wrong-password"), Map.class);
        assertThat(wrongPassword.getStatusCode().value()).isEqualTo(401);

        TestApi.Session session = api().login(login, DEMO_PASSWORD);
        Map<?, ?> me = api().get(session, "/api/v1/auth/me", Map.class).getBody();
        assertThat(me.get("loginName")).isEqualTo(login);
        assertThat((List<?>) me.get("roles")).isEmpty();
    }

    @Test
    void logoutFailurePreservesTheSessionAndRetryOnlyRevokesThatSession() {
        String login = uniqueLogin("logout");
        fixtures.user(login, "ANNOTATOR");
        var session = login(login);
        var other = login(login);
        String logout = "/api/v1/auth/logout";
        String me = "/api/v1/auth/me";

        assertThat(api().postNoCsrf(session, logout, Map.of(), Map.class).getStatusCode().value()).isEqualTo(403);
        assertThat(api().get(session, me, Map.class).getBody()).containsEntry("userId", session.userId());
        var result = api().post(session, logout, Map.of(), Void.class);
        assertThat(result.getStatusCode().value()).isEqualTo(204);
        assertThat(result.getHeaders().getFirst("Set-Cookie")).contains("LAWARG_SESSION=", "Max-Age=0");
        assertThat(api().get(session, me, Map.class).getStatusCode().value()).isEqualTo(401);
        assertThat(api().post(session, logout, Map.of(), Void.class).getStatusCode().value()).isEqualTo(204);
        assertThat(api().get(other, me, Map.class).getBody()).containsEntry("userId", other.userId());
    }

    @Test
    void writeRequestWithoutCsrfTokenIsRejected() {
        String login = uniqueLogin("csrf");
        api().register(login, "CSRF 用户", DEMO_PASSWORD);
        TestApi.Session session = api().login(login, DEMO_PASSWORD);
        ResponseEntity<Map> response = api().postNoCsrf(session, "/api/v1/role-applications",
                Map.of("requestedRole", "STUDENT"), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(response.getBody().get("code")).isEqualTo("CSRF_FAILED");
    }

    @Test
    void roleApplicationRequiresAdminApprovalAndTakesEffectImmediately() {
        String adminLogin = uniqueLogin("admin");
        UUID adminId = fixtures.user(adminLogin, "ADMIN");
        String login = uniqueLogin("applicant");
        api().register(login, "申请人", DEMO_PASSWORD);
        TestApi.Session applicant = api().login(login, DEMO_PASSWORD);

        ResponseEntity<Map> applied = write(applicant, HttpMethod.POST, "/api/v1/role-applications",
                Map.of("requestedRole", "ANNOTATOR", "reason", "希望参与标注"), null, UUID.randomUUID(), Map.class);
        assertThat(applied.getStatusCode().value()).isEqualTo(201);
        assertThat(applied.getBody().get("state")).isEqualTo("PENDING");

        Map<?, ?> meBefore = api().get(applicant, "/api/v1/auth/me", Map.class).getBody();
        assertThat((List<?>) meBefore.get("roles")).isEmpty();

        TestApi.Session admin = api().login(adminLogin, DEMO_PASSWORD);
        List<?> pending = api().get(admin, "/api/v1/admin/role-applications", List.class).getBody();
        assertThat(pending).isNotEmpty();
        String applicationId = applied.getBody().get("id").toString();

        String decisionPath = "/api/v1/admin/role-applications/" + applicationId + "/decision";
        UUID decisionKey = UUID.randomUUID();
        ResponseEntity<Map> decided = write(admin, HttpMethod.POST, decisionPath,
                Map.of("decision", "APPROVE"), 0L, decisionKey, Map.class);
        assertThat(decided.getStatusCode().value()).isEqualTo(200);
        assertThat(decided.getBody().get("state")).isEqualTo("APPROVED");

        // 已审批的重复或反向决定不再改变结果。
        var opposite = write(admin, HttpMethod.POST, decisionPath, Map.of("decision", "REJECT"),
                1L, UUID.randomUUID(), Map.class);
        assertThat(opposite.getStatusCode().value()).isEqualTo(409);
        var again = write(admin, HttpMethod.POST, decisionPath, Map.of("decision", "APPROVE"),
                0L, decisionKey, Map.class);
        assertThat(again.getBody()).isEqualTo(decided.getBody());

        Map<?, ?> meAfter = api().get(applicant, "/api/v1/auth/me", Map.class).getBody();
        List<?> rolesAfter = (List<?>) meAfter.get("roles");
        assertThat(rolesAfter).hasSize(1);
        assertThat(rolesAfter.get(0)).isEqualTo("ANNOTATOR");
    }

    @Test
    void privilegedRolesCannotBeSelfApplied() {
        String login = uniqueLogin("selfapply");
        api().register(login, "普通用户", DEMO_PASSWORD);
        TestApi.Session session = api().login(login, DEMO_PASSWORD);
        ResponseEntity<Map> response = write(session, HttpMethod.POST, "/api/v1/role-applications",
                Map.of("requestedRole", "TEACHER"), null, UUID.randomUUID(), Map.class);
        assertThat(response.getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void disabledAccountCannotLoginAndPasswordResetRevokesSessions() {
        String adminLogin = uniqueLogin("admin2");
        fixtures.user(adminLogin, "ADMIN");
        TestApi.Session admin = api().login(adminLogin, DEMO_PASSWORD);
        String login = uniqueLogin("target");
        ResponseEntity<Map> created = write(admin, HttpMethod.POST, "/api/v1/admin/users", Map.of(
                "loginName", login, "displayName", "目标账号", "password", DEMO_PASSWORD,
                "roles", List.of("STUDENT")), null, UUID.randomUUID(), Map.class);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        String userId = created.getBody().get("userId").toString();

        TestApi.Session target = api().login(login, DEMO_PASSWORD);
        assertThat(api().get(target, "/api/v1/auth/me", Map.class).getStatusCode().value()).isEqualTo(200);

        ResponseEntity<Void> reset = write(admin, HttpMethod.POST, "/api/v1/admin/users/" + userId + "/password-reset",
                Map.of("password", "new-password-123"), 0L, null, Void.class);
        assertThat(reset.getStatusCode().value()).isEqualTo(204);
        // 重置口令立即撤销原会话
        assertThat(api().get(target, "/api/v1/auth/me", Map.class).getStatusCode().value()).isEqualTo(401);

        ResponseEntity<Map> disabled = write(admin, HttpMethod.PATCH, "/api/v1/admin/users/" + userId + "/status",
                Map.of("status", "DISABLED"), 1L, UUID.randomUUID(), Map.class);
        assertThat(disabled.getStatusCode().is2xxSuccessful()).isTrue();
        ResponseEntity<Map> loginAttempt = rest.postForEntity("/api/v1/auth/login",
                Map.of("loginName", login, "password", "new-password-123"), Map.class);
        assertThat(loginAttempt.getStatusCode().value()).isEqualTo(401);
    }

    private <T> ResponseEntity<T> write(TestApi.Session user, HttpMethod method, String path,
                                        Object body, Long revision, UUID key, Class<T> responseType) {
        var headers = api().headers(user, true);
        if (revision != null) headers.setIfMatch("\"" + revision + "\"");
        if (key != null) headers.set("Idempotency-Key", key.toString());
        return rest.exchange(path, method, new HttpEntity<>(body, headers), responseType);
    }

    @Test
    void unassignedUsersCannotReadTaskDataEvenWithRole() {
        World world = world("perm");
        Map<String, Object> task = createFormalTask(world, "权限测试任务");
        UUID taskId = UUID.fromString(task.get("id").toString());

        String outsiderLogin = uniqueLogin("outsider");
        fixtures.user(outsiderLogin, "ANNOTATOR");
        TestApi.Session outsider = api().login(outsiderLogin, DEMO_PASSWORD);

        assertThat(api().get(outsider, "/api/v1/tasks/" + taskId, Map.class).getStatusCode().value())
                .isEqualTo(404);
        assertThat(api().get(outsider, "/api/v1/tasks/" + taskId + "/drafts/me", Map.class)
                .getStatusCode().value()).isEqualTo(403);

        String adminLogin = uniqueLogin("admin3");
        fixtures.user(adminLogin, "ADMIN");
        TestApi.Session admin = api().login(adminLogin, DEMO_PASSWORD);
        // 管理员身份不自动取得任务数据访问资格
        assertThat(api().get(admin, "/api/v1/tasks/" + taskId + "/drafts/me", Map.class)
                .getStatusCode().value()).isEqualTo(403);
        assertThat(api().get(admin, "/api/v1/tasks/" + taskId, Map.class).getStatusCode().value())
                .isEqualTo(404);
    }
}
