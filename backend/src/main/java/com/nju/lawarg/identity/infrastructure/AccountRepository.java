package com.nju.lawarg.identity.infrastructure;

import com.nju.lawarg.identity.domain.UserAccount;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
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
