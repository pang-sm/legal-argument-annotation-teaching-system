package com.nju.lawarg.annotation.infrastructure;

import com.nju.lawarg.annotation.domain.MetricDefinition;
import com.nju.lawarg.annotation.domain.MetricRecord;
import com.nju.lawarg.common.Json;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class MetricRepository {

    private static final RowMapper<MetricDefinition> DEF_MAPPER = (rs, i) -> new MetricDefinition(
            rs.getObject("id", UUID.class),
            rs.getString("stage"),
            rs.getString("unit"),
            rs.getString("formula"),
            rs.getString("missing_policy"),
            rs.getString("version_code"),
            rs.getString("state"),
            rs.getObject("confirmed_by", UUID.class),
            rs.getTimestamp("confirmed_at") == null ? null : rs.getTimestamp("confirmed_at").toInstant(),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbc;

    public MetricRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insertDefinition(MetricDefinition d) {
        jdbc.update("""
                insert into metric_definition (id, stage, unit, formula, missing_policy, version_code,
                                               state, confirmed_by, confirmed_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, d.id(), d.stage(), d.unit(), d.formula(), d.missingPolicy(), d.versionCode(),
                d.state(), d.confirmedBy(), d.confirmedAt() == null ? null : java.sql.Timestamp.from(d.confirmedAt()));
    }

    public Optional<MetricDefinition> findDefinition(UUID id) {
        return jdbc.query("select * from metric_definition where id = ?", DEF_MAPPER, id)
                .stream().findFirst();
    }

    public Optional<MetricDefinition> findDefinitionByCode(String code) {
        return jdbc.query("select * from metric_definition where version_code = ?", DEF_MAPPER, code)
                .stream().findFirst();
    }

    public List<MetricDefinition> listDefinitions() {
        return jdbc.query("select * from metric_definition order by created_at", DEF_MAPPER);
    }

    public void confirmDefinition(UUID id, UUID confirmedBy) {
        jdbc.update("update metric_definition set state = 'CONFIRMED', confirmed_by = ?, confirmed_at = now() "
                + "where id = ?", confirmedBy, id);
    }

    public void insertRecord(UUID id, UUID taskId, UUID definitionId, List<String> inputIds,
                             String scopeHash, BigDecimal numerator, BigDecimal denominator,
                             BigDecimal value, String evidence, UUID recordedBy, boolean confirmed) {
        jdbc.update("""
                insert into metric_record (id, task_id, definition_id, input_ids, scope_hash,
                                           numerator, denominator, value, evidence, recorded_by, confirmed)
                values (?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?)
                """, id, taskId, definitionId, Json.write(inputIds), scopeHash,
                numerator, denominator, value, evidence, recordedBy, confirmed);
    }

    public List<MetricRecord> records(UUID taskId) {
        return jdbc.query("select * from metric_record where task_id = ? order by created_at desc",
                (rs, i) -> new MetricRecord(
                        rs.getObject("id", UUID.class),
                        rs.getObject("task_id", UUID.class),
                        rs.getObject("definition_id", UUID.class),
                        Json.readList(rs.getString("input_ids"), String.class),
                        rs.getString("scope_hash"),
                        rs.getBigDecimal("numerator"),
                        rs.getBigDecimal("denominator"),
                        rs.getBigDecimal("value"),
                        rs.getString("evidence"),
                        rs.getObject("recorded_by", UUID.class),
                        rs.getBoolean("confirmed"),
                        rs.getTimestamp("created_at").toInstant()),
                taskId);
    }

    public Optional<MetricRecord> findRecord(UUID id) {
        List<MetricRecord> rows = jdbc.query("select * from metric_record where id = ?",
                (rs, i) -> new MetricRecord(
                        rs.getObject("id", UUID.class),
                        rs.getObject("task_id", UUID.class),
                        rs.getObject("definition_id", UUID.class),
                        Json.readList(rs.getString("input_ids"), String.class),
                        rs.getString("scope_hash"),
                        rs.getBigDecimal("numerator"),
                        rs.getBigDecimal("denominator"),
                        rs.getBigDecimal("value"),
                        rs.getString("evidence"),
                        rs.getObject("recorded_by", UUID.class),
                        rs.getBoolean("confirmed"),
                        rs.getTimestamp("created_at").toInstant()),
                id);
        return rows.stream().findFirst();
    }
}
