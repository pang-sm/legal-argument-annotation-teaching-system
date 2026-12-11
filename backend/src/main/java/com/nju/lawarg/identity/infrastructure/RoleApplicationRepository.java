package com.nju.lawarg.identity.infrastructure;

import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.identity.domain.RoleApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class RoleApplicationRepository {
    private static final RowMapper<RoleApplication> MAPPER = (rs, row) -> {
        var decidedAt = rs.getTimestamp("decided_at");
        return new RoleApplication(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getString("requested_role"), rs.getString("state"), rs.getString("reason"),
                rs.getObject("decided_by", UUID.class), decidedAt == null ? null : decidedAt.toInstant(),
                rs.getTimestamp("created_at").toInstant(), rs.getLong("revision"));
    };

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public RoleApplicationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
    }

    public RoleApplication insert(UUID id, UUID userId, String role, String reason) {
        return jdbc.queryForObject("""
                insert into role_application (id, user_id, requested_role, state, reason)
                values (?, ?, ?, 'PENDING', ?) returning *
                """, MAPPER, id, userId, role, reason);
    }

    public Optional<RoleApplication> findById(UUID id) {
        return jdbc.query("select * from role_application where id = ?", MAPPER, id).stream().findFirst();
    }

    public Optional<RoleApplication> lockById(UUID id) {
        return jdbc.query("select * from role_application where id = ? for update", MAPPER, id)
                .stream().findFirst();
    }

    public boolean pendingExists(UUID userId, String role) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from role_application
                where user_id = ? and requested_role = ? and state = 'PENDING')
                """, Boolean.class, userId, role));
    }

    public RoleApplication decide(UUID id, String state, UUID decidedBy) {
        return jdbc.queryForObject("""
                update role_application set state = ?, decided_by = ?, decided_at = now(),
                    revision = revision + 1, updated_at = now()
                where id = ? and state = 'PENDING' returning *
                """, MAPPER, state, decidedBy, id);
    }

    public PageView<RoleApplication> list(UUID userId, String state, String role, PageRequest page) {
        var params = new MapSqlParameterSource().addValue("user", userId, Types.OTHER)
                .addValue("state", state, Types.VARCHAR).addValue("role", role, Types.VARCHAR)
                .addValue("limit", page.pageSize()).addValue("offset", page.offset());
        String filters = """
                from role_application
                where (cast(:user as uuid) is null or user_id = :user)
                  and (:state is null or state = :state)
                  and (:role is null or requested_role = :role)
                """;
        long count = named.queryForObject("select count(*) " + filters, params, Long.class);
        var items = named.query("select * " + filters + "order by created_at desc, id limit :limit offset :offset",
                params, MAPPER);
        return PageView.of(page, items, count);
    }

    public List<RoleApplication> listByUser(UUID userId) {
        return jdbc.query("""
                select * from role_application where user_id = ? order by created_at desc, id
                """, MAPPER, userId);
    }
}
