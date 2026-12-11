package com.nju.lawarg;

import com.nju.lawarg.support.AbstractFlowIT;
import com.nju.lawarg.support.TestApi;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class IdentityContractIT extends AbstractFlowIT {
    @Test
    void anonymousRegistrationReplaysOnceAndKeepsCredentialsOutOfReceipts() throws Exception {
        String login = uniqueLogin("replay");
        String secret = "synthetic-test-credential";
        String path = "/api/v1/auth/register";
        Map<String, Object> body = Map.of("loginName", login, "displayName", "并发注册", "password", secret);
        UUID key = UUID.randomUUID();
        assertThat(request(null, HttpMethod.POST, path, body, null, null).getStatusCode().value()).isEqualTo(428);
        var responses = concurrently(() -> request(null, HttpMethod.POST, path, body, null, key),
                () -> request(null, HttpMethod.POST, path, body, null, key));
        assertThat(responses).allSatisfy(r -> assertThat(r.getStatusCode().value()).isEqualTo(201));
        assertThat(responses.getFirst().getBody()).isEqualTo(responses.getLast().getBody());
        var conflicting = request(null, HttpMethod.POST, path, Map.of("loginName", login, "displayName", "并发注册",
                "password", "a-different-password"), null, key);
        assertThat(conflicting.getStatusCode().value()).isEqualTo(409);
        assertThat(conflicting.getBody()).containsEntry("code", "IDEMPOTENCY_CONFLICT");
        assertThat(request(null, HttpMethod.POST, path, body, null, UUID.randomUUID()).getBody())
                .containsEntry("code", "LOGIN_NAME_TAKEN");
        assertThat(jdbc.queryForObject("select count(*) from user_account where login_name=?", Long.class, login))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("select response_body::text from anonymous_registration_receipt where operation_id=?",
                String.class, key)).doesNotContain(secret, "passwordHash", "password");
        assertThat(jdbc.queryForObject("select request_hash from anonymous_registration_receipt where operation_id=?",
                String.class, key)).hasSize(64);

        var otherBody = Map.of("loginName", uniqueLogin("same-name"), "displayName", "重复账号", "password", secret);
        var duplicateAccounts = concurrently(
                () -> request(null, HttpMethod.POST, path, otherBody, null, UUID.randomUUID()),
                () -> request(null, HttpMethod.POST, path, otherBody, null, UUID.randomUUID()));
        assertThat(duplicateAccounts.stream().map(r -> r.getStatusCode().value()).toList())
                .containsExactlyInAnyOrder(201, 409);
        assertThat(duplicateAccounts.stream().filter(r -> r.getStatusCode().value() == 409)
                .findFirst().orElseThrow().getBody()).containsEntry("code", "LOGIN_NAME_TAKEN");
    }

    @Test
    void roleApplicationAndDecisionReplayAndConcurrentOppositeDecisionCannotWin() throws Exception {
        var applicant = user("applicant");
        var admin = user("reviewer", "ADMIN");
        var outsider = user("outsider");
        var endpoint = "/api/v1/role-applications";
        UUID key = UUID.randomUUID();
        Map<String, Object> apply = Map.of("requestedRole", "ANNOTATOR", "reason", "synthetic");
        var requests = concurrently(() -> request(applicant, HttpMethod.POST, endpoint, apply, null, key),
                () -> request(applicant, HttpMethod.POST, endpoint, apply, null, key));
        assertThat(requests).allSatisfy(r -> assertThat(r.getStatusCode().value()).isEqualTo(201));
        assertThat(requests.getFirst().getBody()).isEqualTo(requests.getLast().getBody());
        var pending = requests.getFirst();
        assertThat(pending.getStatusCode().value()).isEqualTo(201);
        assertThat(pending.getHeaders().getETag()).isEqualTo("\"0\"");
        String id = pending.getBody().get("id").toString();
        assertThat(api().get(admin, endpoint + "?state=PENDING&userId=" + applicant.userId(), Map.class).getBody())
                .containsEntry("total", 1)
                .hasEntrySatisfying("items", rows -> assertThat(rows.toString())
                        .contains(id, "applicantName", "applicantRoles"));
        assertThat(request(applicant, HttpMethod.POST, endpoint, apply, null, UUID.randomUUID()).getBody())
                .containsEntry("code", "APPLICATION_PENDING");
        assertThat(request(applicant, HttpMethod.POST, endpoint, Map.of("requestedRole", "STUDENT"), null, key)
                .getStatusCode().value()).isEqualTo(409);
        assertThat(api().get(outsider, endpoint + "?userId=" + applicant.userId(), Map.class).getBody())
                .containsEntry("total", 0).containsEntry("items", List.of());
        String decision = endpoint + "/" + id + "/decision";
        assertThat(request(outsider, HttpMethod.POST, decision, Map.of("decision", "APPROVE"), 0L, UUID.randomUUID())
                .getStatusCode().value()).isEqualTo(403);
        assertThat(request(admin, HttpMethod.POST, decision, Map.of("decision", "APPROVE"), null, UUID.randomUUID())
                .getStatusCode().value()).isEqualTo(428);

        UUID approveKey = UUID.randomUUID();
        UUID rejectKey = UUID.randomUUID();
        var responses = concurrently(
                () -> request(admin, HttpMethod.POST, decision, Map.of("decision", "APPROVE"), 0L, approveKey),
                () -> request(admin, HttpMethod.POST, decision, Map.of("decision", "REJECT"), 0L, rejectKey));
        assertThat(responses.stream().map(r -> r.getStatusCode().value()).toList()).containsExactlyInAnyOrder(200, 412);
        var winner = responses.stream().filter(r -> r.getStatusCode().is2xxSuccessful()).findFirst().orElseThrow();
        boolean approved = "APPROVED".equals(winner.getBody().get("state"));
        var replay = request(admin, HttpMethod.POST, decision, Map.of("decision", approved ? "APPROVE" : "REJECT"),
                0L, approved ? approveKey : rejectKey);
        assertThat(replay.getBody()).isEqualTo(winner.getBody());
        assertThat(replay.getHeaders().getETag()).isEqualTo("\"1\"");
        assertThat(request(applicant, HttpMethod.POST, endpoint, apply, null, key).getBody()).isEqualTo(pending.getBody());
        assertThat(jdbc.queryForObject("select count(*) from role_grant where user_id=? and role_code='ANNOTATOR' and revoked_at is null",
                Long.class, UUID.fromString(applicant.userId()))).isEqualTo(approved ? 1L : 0L);
        assertThat(jdbc.queryForObject("select count(*) from operation_receipt where scope_id=?",
                Long.class, UUID.fromString(id))).isEqualTo(1L);
    }

    @Test
    void accountRoleChangesCannotOverwriteConcurrentChangesAndReplayOriginalResult() throws Exception {
        var admin = user("admin", "ADMIN");
        String login = uniqueLogin("managed");
        String endpoint = "/api/v1/users";
        UUID createKey = UUID.randomUUID();
        Map<String, Object> input = Map.of("loginName", login, "displayName", "受管账号", "password", DEMO_PASSWORD);
        var created = request(admin, HttpMethod.POST, endpoint, input, null, createKey);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        String id = created.getBody().get("userId").toString();
        String rolePath = endpoint + "/" + id + "/roles";
        UUID key = UUID.randomUUID();
        Map<String, Object> grant = Map.of("grant", List.of("STUDENT"));
        assertThat(request(admin, HttpMethod.PATCH, rolePath, grant, null, key).getStatusCode().value()).isEqualTo(428);
        var updated = request(admin, HttpMethod.PATCH, rolePath, grant, 0L, key);
        assertThat(updated.getBody()).containsEntry("roles", List.of("STUDENT"));
        assertThat(updated.getHeaders().getETag()).isEqualTo("\"1\"");
        assertThat(request(admin, HttpMethod.PATCH, rolePath, Map.of("grant", List.of("TEACHER")), 0L, UUID.randomUUID())
                .getStatusCode().value()).isEqualTo(412);
        var later = request(admin, HttpMethod.PATCH, rolePath, Map.of("grant", List.of("TEACHER")), 1L, UUID.randomUUID());
        assertThat(later.getBody()).containsEntry("roles", List.of("STUDENT", "TEACHER"));
        assertThat(request(admin, HttpMethod.PATCH, rolePath, grant, 0L, key).getBody()).isEqualTo(updated.getBody());
        assertThat(request(admin, HttpMethod.POST, endpoint, input, null, createKey).getBody()).isEqualTo(created.getBody());
        assertThat(api().get(admin, endpoint + "?keyword=" + login + "&role=TEACHER&pageSize=1", Map.class).getBody())
                .containsEntry("total", 1).containsEntry("pageSize", 1);
        var creator = user("creator", "CREATOR");
        assertThat(api().get(creator, endpoint + "?role=STUDENT", Map.class).getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void assignmentDirectoriesExposeOnlyTheRequestedRoleAndDisplayName() {
        var creator = user("directory-creator", "CREATOR");
        String loginName = uniqueLogin("assignable");
        var candidate = fixtures.user(loginName, "ANNOTATOR", "ADMIN");
        String displayName = uniqueLogin("visible-name");
        jdbc.update("update user_account set display_name=? where id=?", displayName, candidate);
        var endpoint = "/api/v1/users?role=ANNOTATOR";
        var result = api().get(creator, endpoint + "&keyword=" + displayName, Map.class).getBody();
        assertThat(result).containsEntry("items", List.of(Map.of(
                "id", candidate.toString(), "displayName", displayName, "role", "ANNOTATOR")));
        assertThat(api().get(creator, endpoint + "&keyword=" + loginName, Map.class).getBody()).containsEntry("total", 0);
        assertThat(api().get(creator, endpoint + "&page=bad", Map.class).getStatusCode().value()).isEqualTo(422);
        var directoryPath = "/api/v1/directory/users?role=ANNOTATOR";
        List<?> candidates = api().get(creator, directoryPath, List.class).getBody();
        assertThat(candidates).anySatisfy(row -> assertThat(row).isEqualTo(Map.of(
                "id", candidate.toString(), "displayName", displayName, "role", "ANNOTATOR")));
        assertThat(api().get(creator, "/api/v1/directory/users?role=ADMIN", Map.class)
                .getStatusCode().value()).isEqualTo(403);
    }

    private TestApi.Session user(String prefix, String... roles) {
        String login = uniqueLogin(prefix);
        fixtures.user(login, roles);
        return login(login);
    }

    private ResponseEntity<Map> request(TestApi.Session session, HttpMethod method, String path,
                                        Object body, Long revision, UUID key) {
        var headers = api().headers(session, true);
        if (revision != null) headers.setIfMatch("\"" + revision + "\"");
        if (key != null) headers.set("Idempotency-Key", key.toString());
        return rest.exchange(path, method, new HttpEntity<>(body, headers), Map.class);
    }

    private List<ResponseEntity<Map>> concurrently(Supplier<ResponseEntity<Map>> left,
                                                    Supplier<ResponseEntity<Map>> right) throws Exception {
        var gate = new CountDownLatch(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> { gate.countDown(); gate.await(); return left.get(); });
            var second = pool.submit(() -> { gate.countDown(); gate.await(); return right.get(); });
            return List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));
        }
    }
}
