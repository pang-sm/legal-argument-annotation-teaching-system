package com.nju.lawarg.common;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * 审计事件。只记录授权、提交、裁定、指南启用、示范发布等关键动作，
 * 不写口令、会话令牌或无关文书全文。
 */
@Component
public class AuditLog {

    private final JdbcTemplate jdbc;

    public AuditLog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(UUID actorId, String action, String resourceKind, UUID resourceId,
                       UUID operationId, Map<String, Object> summary) {
        jdbc.update("""
                insert into audit_event (id, actor_id, action, resource_kind, resource_id, operation_id, summary)
                values (?, ?, ?, ?, ?, ?, ?::jsonb)
                """, UUID.randomUUID(), actorId, action, resourceKind, resourceId, operationId,
                Json.write(summary == null ? Map.of() : summary));
    }
}
