package com.nju.lawarg.identity.infrastructure;

import com.nju.lawarg.identity.domain.RoleApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class RoleApplicationRepository {

    private final JdbcTemplate jdbc;

    public RoleApplicationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(RoleApplication app) {
        jdbc.update("""
                insert into role_application (id, user_id, requested_role, state, reason)
                values (?, ?, ?, ?, ?)
                """, app.id(), app.userId(), app.requestedRole(), app.state(), app.reason());
    }

    public Optional<RoleApplication> findById(UUID id) {
        return jdbc.query("""
                        select id, user_id, requested_role, state, reason, decided_by, decided_at, created_at
                        from role_application where id = ?
                        """,
                (rs, i) -> new RoleApplication(
                        rs.getObject("id", UUID.class),
                        rs.getObject("user_id", UUID.class),
                        rs.getString("requested_role"),
                        rs.getString("state"),
                        rs.getString("reason"),
                        rs.getObject("decided_by", UUID.class),
                        rs.getTimestamp("decided_at") == null ? null : rs.getTimestamp("decided_at").toInstant(),
                        rs.getTimestamp("created_at").toInstant()),
                id).stream().findFirst();
    }

    public boolean pendingExists(UUID userId, String role) {
        Integer n = jdbc.queryForObject("""
                select count(*) from role_application
                where user_id = ? and requested_role = ? and state = 'PENDING'
                """, Integer.class, userId, role);
        return n != null && n > 0;
    }

    public int decide(UUID id, String state, UUID decidedBy) {
        return jdbc.update("""
                update role_application set state = ?, decided_by = ?, decided_at = now()
                where id = ? and state = 'PENDING'
                """, state, decidedBy, id);
    }

    public List<RoleApplication> list(String state) {
        String sql = """
                select id, user_id, requested_role, state, reason, decided_by, decided_at, created_at
                from role_application
                """ + (state == null ? "" : " where state = ? ") + " order by created_at";
        if (state == null) {
            return jdbc.query(sql, this::mapRow);
        }
        return jdbc.query(sql, this::mapRow, state);
    }

    public List<RoleApplication> listByUser(UUID userId) {
        return jdbc.query("""
                select id, user_id, requested_role, state, reason, decided_by, decided_at, created_at
                from role_application where user_id = ? order by created_at desc
                """, this::mapRow, userId);
    }

    private RoleApplication mapRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        var decidedAt = rs.getTimestamp("decided_at");
        return new RoleApplication(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getString("requested_role"),
                rs.getString("state"),
                rs.getString("reason"),
                rs.getObject("decided_by", UUID.class),
                decidedAt == null ? null : decidedAt.toInstant(),
                rs.getTimestamp("created_at").toInstant());
    }
}
