package com.nju.lawarg.annotation.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

/**
 * 幂等回执。同键同载荷返回原结果，同键不同载荷返回冲突。
 * 回执与快照在同一事务中写入，避免“提交成功但回执丢失”导致重复快照。
 */
@Repository
public class ReceiptRepository {

    public record Receipt(UUID resultId, String resultKind, String requestHash, String responseBody) {
    }

    private final JdbcTemplate jdbc;

    public ReceiptRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void lock(UUID actorId, String scopeKind, UUID scopeId, UUID operationId) {
        String key = actorId + ":" + scopeKind + ":" + scopeId + ":" + operationId;
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))",
                (org.springframework.jdbc.core.ResultSetExtractor<Void>) result -> null, key);
    }

    public List<Receipt> find(UUID actorId, String scopeKind, UUID scopeId, UUID operationId) {
        return jdbc.query("select result_id, result_kind, request_hash, response_body::text from operation_receipt "
                        + "where actor_id = ? and scope_kind = ? and scope_id = ? and operation_id = ?",
                (rs, i) -> new Receipt(rs.getObject("result_id", UUID.class),
                        rs.getString("result_kind"), rs.getString("request_hash"), rs.getString("response_body")),
                actorId, scopeKind, scopeId, operationId);
    }

    public void insert(UUID actorId, String scopeKind, UUID scopeId, UUID operationId,
                       String requestHash, UUID resultId, String resultKind) {
        insert(actorId, scopeKind, scopeId, operationId, requestHash, resultId, resultKind, null);
    }

    public void insert(UUID actorId, String scopeKind, UUID scopeId, UUID operationId,
                       String requestHash, UUID resultId, String resultKind, String responseBody) {
        jdbc.update("""
                insert into operation_receipt (id, actor_id, scope_kind, scope_id, operation_id,
                                               request_hash, result_id, result_kind, response_body)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                """, UUID.randomUUID(), actorId, scopeKind, scopeId, operationId, requestHash,
                resultId, resultKind, responseBody);
    }
}
