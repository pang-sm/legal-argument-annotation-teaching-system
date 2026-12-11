package com.nju.lawarg.common;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persists the response in the same transaction as a successful mutation. */
@Repository
public class OperationReceipts {

    public static final UUID CREATION_SCOPE = new UUID(0, 0);

    public record Key(UUID actorId, String scopeKind, UUID scopeId, UUID operationId) {
    }

    private final JdbcTemplate jdbc;

    public OperationReceipts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static UUID requireOperation(String header) {
        if (header == null || header.isBlank()) {
            throw new ApiException(HttpStatus.PRECONDITION_REQUIRED, ErrorCodes.MISSING_OPERATION_ID,
                    "请求必须携带 Idempotency-Key");
        }
        return IdempotencyKey.resolve(header, null);
    }

    public static String requestHash(Object normalizedBody) {
        return Hashes.sha256(Json.write(normalizedBody));
    }

    public void lock(Key key) {
        lock("operation:" + key.actorId() + ":" + key.scopeKind() + ":" + key.scopeId() + ":" + key.operationId());
    }

    /** Serializes concurrent delivery of the same operation even before its receipt exists. */
    public void lock(String scope) {
        jdbc.queryForObject("select 1 from pg_advisory_xact_lock(hashtextextended(?, 0))",
                Integer.class, scope);
    }

    public record Receipt(UUID resultId, String resultKind, String requestHash, String responseBody) {}

    public Optional<Receipt> find(Key key) {
        return find(key.actorId(), key.scopeKind(), key.scopeId(), key.operationId()).stream().findFirst();
    }

    public void lock(UUID actorId, String scopeKind, UUID scopeId, UUID operationId) {
        lock(actorId + ":" + scopeKind + ":" + scopeId + ":" + operationId);
    }

    public List<Receipt> find(UUID actorId, String scopeKind, UUID scopeId, UUID operationId) {
        return jdbc.query("""
                select result_id, result_kind, request_hash, response_body::text
                from operation_receipt
                where actor_id = ? and scope_kind = ? and scope_id = ? and operation_id = ?
                """,
                (rs, row) -> new Receipt(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4)),
                actorId, scopeKind, scopeId, operationId);
    }

    public <T> Optional<T> replay(Key key, String requestHash, Class<T> responseType) {
        return find(key).map(receipt -> {
            requireMatchingHash(receipt.requestHash(), requestHash);
            return Json.read(receipt.responseBody(), responseType);
        });
    }

    public void save(Key key, String requestHash, UUID resultId, String resultKind, Object response) {
        insert(key.actorId(), key.scopeKind(), key.scopeId(), key.operationId(), requestHash, resultId, resultKind,
                Json.write(response));
    }

    public void insert(UUID actorId, String scopeKind, UUID scopeId, UUID operationId,
                       String requestHash, UUID resultId, String resultKind) {
        insert(actorId, scopeKind, scopeId, operationId, requestHash, resultId, resultKind, null);
    }

    public void insert(UUID actorId, String scopeKind, UUID scopeId, UUID operationId,
                       String requestHash, UUID resultId, String resultKind, String response) {
        jdbc.update("""
                insert into operation_receipt
                    (id, actor_id, scope_kind, scope_id, operation_id, request_hash, result_id, result_kind, response_body)
                values (?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb))
                """, UUID.randomUUID(), actorId, scopeKind, scopeId, operationId, requestHash, resultId, resultKind, response);
    }

    public static void requireMatchingHash(String stored, String received) {
        if (!stored.equals(received)) {
            throw ApiException.conflict(ErrorCodes.IDEMPOTENCY_CONFLICT, "同一 Idempotency-Key 已用于不同请求");
        }
    }
}
