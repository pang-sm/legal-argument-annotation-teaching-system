package com.nju.lawarg.identity.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Repository
public class RoleGrantRepository {

    public record GrantRow(UUID id, UUID userId, String roleCode, Instant grantedAt, Instant revokedAt) {
    }

    private final JdbcTemplate jdbc;

    public RoleGrantRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void grant(UUID userId, String roleCode, UUID grantedBy) {
        jdbc.update("""
                insert into role_grant (id, user_id, role_code, granted_by)
                values (?, ?, ?, ?)
                """, UUID.randomUUID(), userId, roleCode, grantedBy);
    }

    public int revoke(UUID userId, String roleCode) {
        return jdbc.update("update role_grant set revoked_at = now() "
                + "where user_id = ? and role_code = ? and revoked_at is null", userId, roleCode);
    }

    public Set<String> activeRoles(UUID userId) {
        List<String> rows = jdbc.queryForList(
                "select role_code from role_grant where user_id = ? and revoked_at is null "
                        + "order by role_code", String.class, userId);
        return new LinkedHashSet<>(rows);
    }

    public Map<UUID, Set<String>> activeRolesAll() {
        Map<UUID, Set<String>> result = new HashMap<>();
        jdbc.query("select user_id, role_code from role_grant where revoked_at is null",
                rs -> {
                    result.computeIfAbsent(rs.getObject("user_id", UUID.class), k -> new LinkedHashSet<>())
                            .add(rs.getString("role_code"));
                });
        return result;
    }

    public List<GrantRow> history(UUID userId) {
        List<GrantRow> rows = new ArrayList<>();
        jdbc.query("select id, user_id, role_code, granted_at, revoked_at from role_grant "
                        + "where user_id = ? order by granted_at",
                rs -> {
                    var revoked = rs.getTimestamp("revoked_at");
                    rows.add(new GrantRow(
                            rs.getObject("id", UUID.class),
                            rs.getObject("user_id", UUID.class),
                            rs.getString("role_code"),
                            rs.getTimestamp("granted_at").toInstant(),
                            revoked == null ? null : revoked.toInstant()));
                }, userId);
        return rows;
    }
}
