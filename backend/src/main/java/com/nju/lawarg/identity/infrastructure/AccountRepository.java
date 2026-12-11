package com.nju.lawarg.identity.infrastructure;

import com.nju.lawarg.common.Json;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.identity.domain.UserAccount;
import static com.nju.lawarg.common.OperationReceipts.requireMatchingHash;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.sql.Types;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;

@Repository
public class AccountRepository {

    private static final RowMapper<UserAccount> MAPPER = (rs, i) -> new UserAccount(
            rs.getObject("id", UUID.class),
            rs.getString("login_name"),
            rs.getString("display_name"),
            rs.getString("password_hash"),
            rs.getString("status"),
            rs.getLong("auth_revision"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant());

    private final JdbcTemplate jdbc;

    public AccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UserAccount account) {
        jdbc.update("""
                insert into user_account (id, login_name, display_name, password_hash, status, auth_revision)
                values (?, ?, ?, ?, ?, ?)
                """, account.id(), account.loginName(), account.displayName(),
                account.passwordHash(), account.status(), account.authRevision());
    }

    public boolean insertIfAvailable(UserAccount account) {
        return jdbc.update("""
                insert into user_account (id, login_name, display_name, password_hash, status, auth_revision)
                values (?, ?, ?, ?, ?, ?)
                on conflict (login_name) do nothing
                """, account.id(), account.loginName(), account.displayName(), account.passwordHash(),
                account.status(), account.authRevision()) == 1;
    }

    public <T> Optional<T> registrationReplay(UUID operationId, String hash, Class<T> responseType) {
        return jdbc.query("""
                select request_hash, response_body::text from anonymous_registration_receipt where operation_id = ?
                """, (rs, row) -> {
                    requireMatchingHash(rs.getString(1), hash);
                    return Json.read(rs.getString(2), responseType);
                }, operationId).stream().findFirst();
    }

    public void saveRegistration(UUID operationId, String hash, UUID userId, Object response) {
        jdbc.update("""
                insert into anonymous_registration_receipt (operation_id, request_hash, user_id, response_body)
                values (?, ?, ?, cast(? as jsonb))
                """, operationId, hash, userId, Json.write(response));
    }

    public void lockAdministration() {
        jdbc.queryForObject("select singleton from identity_administration_lock where singleton for update",
                Boolean.class);
    }

    public Optional<UserAccount> lockById(UUID id) {
        return jdbc.query("select * from user_account where id = ? for update", MAPPER, id).stream().findFirst();
    }

    public Optional<UserAccount> lockForShare(UUID id) {
        return jdbc.query("select * from user_account where id = ? for share", MAPPER, id).stream().findFirst();
    }

    public Optional<UserAccount> lockLoginForShare(String name) {
        return jdbc.query("select * from user_account where login_name = ? for share", MAPPER, name)
                .stream().findFirst();
    }

    public Map<UUID, String> displayNames(Set<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return new NamedParameterJdbcTemplate(jdbc).query(
                "select id, display_name from user_account where id in (:ids)", Map.of("ids", ids), rs -> {
                    Map<UUID, String> names = new HashMap<>();
                    while (rs.next()) {
                        names.put(rs.getObject("id", UUID.class), rs.getString("display_name"));
                    }
                    return names;
                });
    }

    public Optional<UserAccount> findById(UUID id) {
        return jdbc.query("select * from user_account where id = ?", MAPPER, id).stream().findFirst();
    }

    public Optional<UserAccount> findByLoginName(String loginName) {
        return jdbc.query("select * from user_account where login_name = ?", MAPPER, loginName)
                .stream().findFirst();
    }

    public boolean loginNameExists(String loginName) {
        Integer n = jdbc.queryForObject("select count(*) from user_account where login_name = ?",
                Integer.class, loginName);
        return n != null && n > 0;
    }

    public List<UserAccount> findAll() {
        return jdbc.query("select * from user_account order by created_at", MAPPER);
    }

    public PageView<UserAccount> page(String keyword, String role, String status, PageRequest page,
                                      boolean searchLogin) {
        var params = new MapSqlParameterSource().addValue("keyword", keyword, Types.VARCHAR)
                .addValue("role", role, Types.VARCHAR).addValue("status", status, Types.VARCHAR)
                .addValue("limit", page.pageSize()).addValue("offset", page.offset())
                .addValue("searchLogin", searchLogin);
        String filters = """
                from user_account a
                where (:keyword is null or (:searchLogin and strpos(lower(a.login_name), :keyword) > 0)
                       or strpos(lower(a.display_name), :keyword) > 0)
                  and (:status is null or a.status = :status)
                  and (:role is null or exists (
                       select 1 from role_grant r where r.user_id = a.id and r.role_code = :role
                           and r.revoked_at is null))
                """;
        var named = new NamedParameterJdbcTemplate(jdbc);
        long count = named.queryForObject("select count(*) " + filters, params, Long.class);
        var rows = named.query("select a.* " + filters + "order by a.created_at desc, a.id limit :limit offset :offset",
                params, MAPPER);
        return PageView.of(page, rows, count);
    }

    public long countActiveAdministrators() {
        return jdbc.queryForObject("""
                select count(*) from user_account a join role_grant r on r.user_id = a.id
                where a.status = 'ACTIVE' and r.role_code = 'ADMIN' and r.revoked_at is null
                """, Long.class);
    }

    public void updateStatus(UUID id, String status) {
        jdbc.update("update user_account set status = ?, updated_at = now(), auth_revision = auth_revision + 1 "
                + "where id = ?", status, id);
    }

    public void updatePassword(UUID id, String passwordHash) {
        jdbc.update("update user_account set password_hash = ?, updated_at = now(), "
                + "auth_revision = auth_revision + 1 where id = ?", passwordHash, id);
    }

    public void bumpAuthRevision(UUID id) {
        jdbc.update("update user_account set auth_revision = auth_revision + 1, updated_at = now() where id = ?", id);
    }

    public Optional<java.time.Instant> deletedAt(UUID id) {
        List<Timestamp> rows = jdbc.query("select updated_at from user_account where id = ?",
                (rs, i) -> rs.getTimestamp("updated_at"), id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0).toInstant());
    }
}
