package com.nju.lawarg.adjudication.application;

import com.nju.lawarg.adjudication.infrastructure.ComparisonRoundRepository;
import com.nju.lawarg.annotation.application.StructuredMetricRecords;
import com.nju.lawarg.annotation.domain.MetricDefinition;
import com.nju.lawarg.annotation.domain.MetricRecord;
import com.nju.lawarg.annotation.domain.StructuredAgreement;
import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.AuditLog;
import com.nju.lawarg.common.port.SnapshotReadPort;
import com.nju.lawarg.common.port.TaskContextPort;
import com.nju.lawarg.common.port.TaskLockPort;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUserHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class StructuredMetricService {
    private final AuthorizationPolicy auth;
    private final TaskContextPort tasks;
    private final TaskLockPort locks;
    private final ComparisonRoundRepository rounds;
    private final SnapshotReadPort snapshots;
    private final StructuredMetricRecords metrics;
    private final AuditLog audit;

    public StructuredMetricService(AuthorizationPolicy auth, TaskContextPort tasks, TaskLockPort locks,
                                   ComparisonRoundRepository rounds, SnapshotReadPort snapshots,
                                   StructuredMetricRecords metrics, AuditLog audit) {
        this.auth = auth;
        this.tasks = tasks;
        this.locks = locks;
        this.rounds = rounds;
        this.snapshots = snapshots;
        this.metrics = metrics;
        this.audit = audit;
    }

    public record RecordInput(UUID definitionId, UUID comparisonRoundId, List<UUID> snapshotIds,
                              LocalDate periodStart, LocalDate periodEnd) {}

    public record RecordView(UUID id, UUID definitionId, String versionCode, String stage, String unit,
                             String formula, String missingPolicy, UUID comparisonRoundId, UUID segVersionId,
                             List<String> snapshotIds, String scopeHash, LocalDate periodStart, LocalDate periodEnd,
                             BigDecimal numerator, BigDecimal denominator, BigDecimal value, String evidence,
                             boolean confirmed, Instant createdAt) {}

    public record TaskView(List<MetricDefinition> definitions, List<RecordView> records) {}

    @Transactional(readOnly = true)
    public TaskView list(UUID taskId) {
        auth.requireTaskAdjudicator(taskId);
        var definitions = metrics.definitions();
        var records = metrics.list(taskId).stream().map(record -> {
            var definition = definitions.stream().filter(def -> def.id().equals(record.record().definitionId()))
                    .findFirst().orElseThrow();
            return view(record, definition);
        }).toList();
        return new TaskView(definitions, records);
    }

    @Transactional
    public RecordView record(UUID taskId, RecordInput input) {
        auth.requireTaskAdjudicator(taskId);
        locks.lockTask(taskId);
        auth.requireTaskAdjudicator(taskId);
        var task = tasks.context(taskId);
        if (!"FORMAL".equals(task.kind())) {
            throw ApiException.unprocessable("METRIC_NOT_APPLICABLE", "结构化一致性指标只登记正式标注独立提交");
        }
        if (input.definitionId() == null || input.comparisonRoundId() == null || input.snapshotIds() == null
                || input.snapshotIds().size() != 2 || input.snapshotIds().stream().anyMatch(Objects::isNull)
                || input.snapshotIds().getFirst().equals(input.snapshotIds().getLast())) {
            throw ApiException.invalid("INVALID_METRIC_INPUT", "须指定口径、比较轮和两份不同的独立提交");
        }
        validatePeriod(input.periodStart(), input.periodEnd());
        var definition = metrics.definitionForRecord(input.definitionId());
        var algorithm = StructuredAgreement.forDefinition(definition).filter(a -> !"RETIRED".equals(definition.state()))
                .orElseThrow(() -> ApiException.unprocessable("METRIC_NOT_APPLICABLE", "请选择有效的结构化标注口径"));
        var round = rounds.current(taskId);
        if (round == null || !round.id().equals(input.comparisonRoundId())
                || !round.segVersionId().equals(task.activeSegId()) || !round.guideVersionId().equals(task.guideVersionId())) {
            throw ApiException.conflict("STALE_COMPARISON_ROUND", "请重新加载并选择当前有效的冻结比较轮");
        }
        var ids = input.snapshotIds().stream().sorted(Comparator.comparing(UUID::toString)).toList();
        UUID first = ids.getFirst();
        UUID second = ids.getLast();
        var previous = metrics.find(definition.id(), round.id(), first, second,
                input.periodStart(), input.periodEnd());
        if (previous.isPresent()) {
            return view(previous.get(), definition);
        }
        var members = rounds.members(round.id());
        if (members.stream().filter(member -> ids.contains(member.snapshotId()) && member.valid()).count() != 2) {
            throw ApiException.conflict("INVALID_METRIC_SOURCE", "两份提交须来自本轮两名不同作者且仍有效");
        }
        var left = snapshots.load(taskId, first);
        var right = snapshots.load(taskId, second);
        for (var snapshot : List.of(left, right)) {
            LocalDate submittedOn = snapshot.submittedAt().atOffset(ZoneOffset.UTC).toLocalDate();
            if (submittedOn.isBefore(input.periodStart()) || submittedOn.isAfter(input.periodEnd())) {
                throw ApiException.unprocessable("METRIC_INPUT_OUTSIDE_PERIOD", "周期须涵盖两份提交的 UTC 日期");
            }
        }
        var counts = algorithm.count(left, right);
        var value = counts.value();
        String evidence = value == null ? "没有可比较单位，未计算比率" : "根据同一切割的两份冻结提交计算";
        UUID actor = CurrentUserHolder.require().userId();
        var metric = new MetricRecord(UUID.randomUUID(), taskId, definition.id(),
                ids.stream().map(UUID::toString).toList(), task.scopeHash(), BigDecimal.valueOf(counts.numerator()),
                value == null ? null : BigDecimal.valueOf(counts.denominator()), value, evidence, actor,
                definition.confirmed(), null, round.segVersionId(), List.of(), null, null);
        var saved = metrics.append(metric, round.id(), first, second, input.periodStart(), input.periodEnd());
        audit.record(actor, "STRUCTURED_AGREEMENT_RECORDED", "METRIC_RECORD", metric.id(), taskId,
                Map.of("definitionId", definition.id(), "comparisonRoundId", round.id(), "confirmed", metric.confirmed()));
        return view(saved, definition);
    }

    public static void validatePeriod(LocalDate start, LocalDate end) {
        if (start == null || end == null || start.isAfter(end) || start.getYear() < 1 || end.getYear() > 9999) {
            throw ApiException.invalid("INVALID_METRIC_PERIOD", "请提供有效的周期起止日期");
        }
    }

    private static RecordView view(MetricRecord.Structured row, MetricDefinition definition) {
        var record = row.record();
        return new RecordView(record.id(), definition.id(), definition.versionCode(), definition.stage(), definition.unit(),
                definition.formula(), definition.missingPolicy(), row.comparisonRoundId(), row.segVersionId(),
                record.inputIds(), record.scopeHash(), row.periodStart(), row.periodEnd(), record.numerator(),
                record.denominator(), record.value(), record.evidence(), record.confirmed(), record.createdAt());
    }
}
