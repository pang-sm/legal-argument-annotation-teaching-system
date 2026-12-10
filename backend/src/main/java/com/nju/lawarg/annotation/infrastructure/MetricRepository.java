package com.nju.lawarg.annotation.infrastructure;

import com.nju.lawarg.annotation.domain.MetricDefinition;
import com.nju.lawarg.annotation.domain.MetricRecord;
import com.nju.lawarg.common.Json;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDate;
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
            rs.getTimestamp("created_at").toInstant(),
            rs.getString("algorithm_code"), rs.getString("approval_evidence"), rs.getString("approved_by"),
            rs.getObject("approved_on", LocalDate.class));

    private static final RowMapper<MetricRecord> RECORD_MAPPER = (rs, i) -> {
        String detail = rs.getString("detail");
        return new MetricRecord(rs.getObject("id", UUID.class), rs.getObject("task_id", UUID.class),
                rs.getObject("definition_id", UUID.class), Json.readList(rs.getString("input_ids"), String.class),
                rs.getString("scope_hash"), rs.getBigDecimal("numerator"), rs.getBigDecimal("denominator"),
                rs.getBigDecimal("value"), rs.getString("evidence"), rs.getObject("recorded_by", UUID.class),
                rs.getBoolean("confirmed"), rs.getTimestamp("created_at").toInstant(),
                rs.getObject("basis_seg_version_id", UUID.class),
                detail == null ? List.of() : Json.readList(detail, MetricRecord.Pair.class),
                rs.getBigDecimal("min_value"), rs.getObject("pair_count", Integer.class));
    };

    private final JdbcTemplate jdbc;

    public MetricRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insertDefinition(MetricDefinition d) {
        jdbc.update("""
                insert into metric_definition (id, stage, unit, formula, missing_policy, version_code,
                                               state, confirmed_by, confirmed_at, algorithm_code,
                                               approval_evidence, approved_by, approved_on)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, d.id(), d.stage(), d.unit(), d.formula(), d.missingPolicy(), d.versionCode(),
                d.state(), d.confirmedBy(), d.confirmedAt() == null ? null : Timestamp.from(d.confirmedAt()),
                d.algorithmCode(), d.approvalEvidence(), d.approvedBy(), d.approvedOn());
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

    public boolean confirmDefinition(UUID id, UUID adminId, String evidence, String approvedBy, LocalDate approvedOn) {
        return jdbc.update("""
                update metric_definition set state = 'CONFIRMED',
                    confirmed_by = coalesce(confirmed_by, ?), confirmed_at = coalesce(confirmed_at, now()),
                    approval_evidence = ?, approved_by = ?, approved_on = ?
                where id = ? and state <> 'RETIRED' and approval_evidence is null
                """, adminId, evidence, approvedBy, approvedOn, id) == 1;
    }

    public void insertRecord(MetricRecord record) {
        jdbc.update("""
                insert into metric_record (id, task_id, definition_id, input_ids, scope_hash, numerator, denominator,
                                           value, evidence, recorded_by, confirmed, basis_seg_version_id,
                                           detail, min_value, pair_count)
                values (?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)
                """, record.id(), record.taskId(), record.definitionId(), Json.write(record.inputIds()), record.scopeHash(),
                record.numerator(), record.denominator(), record.value(), record.evidence(), record.recordedBy(),
                record.confirmed(), record.basisSegVersionId(), Json.write(record.pairs()), record.minimumValue(),
                record.pairCount());
    }

    public List<MetricRecord> records(UUID taskId) {
        return jdbc.query("select * from metric_record where task_id = ? order by created_at desc, id",
                RECORD_MAPPER, taskId);
    }

    public Optional<MetricRecord> findRecord(UUID id) {
        return jdbc.query("select * from metric_record where id = ?", RECORD_MAPPER, id).stream().findFirst();
    }
}
