package com.nju.lawarg.identity.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class SessionRepository {

    public record SessionRow(UUID id, UUID userId, Instant expiresAt, Instant revokedAt) {
    }

    private final JdbcTemplate jdbc;

    public SessionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID id, String tokenHash, UUID userId, Instant expiresAt) {
        jdbc.update("insert into login_session (id, token_hash, user_id, expires_at) values (?, ?, ?, ?)",
                id, tokenHash, userId, java.sql.Timestamp.from(expiresAt));
    }

    public Optional<SessionRow> findByTokenHash(String tokenHash) {
        return jdbc.query("select id, user_id, expires_at, revoked_at from login_session where token_hash = ?",
                        (rs, i) -> new SessionRow(
                                rs.getObject("id", UUID.class),
                                rs.getObject("user_id", UUID.class),
                                rs.getTimestamp("expires_at").toInstant(),
                                rs.getTimestamp("revoked_at") == null ? null
                                        : rs.getTimestamp("revoked_at").toInstant()),
                        tokenHash)
                .stream().findFirst();
    }

    public void revoke(UUID id) {
        jdbc.update("update login_session set revoked_at = now() where id = ? and revoked_at is null", id);
    }

    public void revokeAllForUser(UUID userId) {
        jdbc.update("update login_session set revoked_at = now() where user_id = ? and revoked_at is null", userId);
    }

    public void deleteExpired() {
        jdbc.update("delete from login_session where expires_at < now()");
    }
}
