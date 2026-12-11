package com.nju.lawarg.annotation.application;

import com.nju.lawarg.annotation.domain.MetricDefinition;
import com.nju.lawarg.annotation.domain.MetricRecord;
import com.nju.lawarg.annotation.domain.StructuredAgreement;
import com.nju.lawarg.annotation.infrastructure.MetricRepository;
import com.nju.lawarg.common.ApiException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 标注模块的指标记录操作，与裁定来源验证共用事务。 */
@Service
public class StructuredMetricRecords {
    private final MetricRepository repository;

    public StructuredMetricRecords(MetricRepository repository) {
        this.repository = repository;
    }

    public List<MetricDefinition> definitions() {
        return repository.listDefinitions().stream().filter(def -> StructuredAgreement.forDefinition(def).isPresent()).toList();
    }

    public MetricDefinition definitionForRecord(UUID id) {
        return repository.lockDefinition(id).orElseThrow(() -> ApiException.notFound("指标口径不存在"));
    }

    public List<MetricRecord.Structured> list(UUID taskId) {
        return repository.structuredRecords(taskId);
    }

    public Optional<MetricRecord.Structured> find(UUID definitionId, UUID roundId, UUID first, UUID second,
                                                  LocalDate start, LocalDate end) {
        return repository.findStructuredRecord(definitionId, roundId, first, second, start, end);
    }

    public MetricRecord.Structured append(MetricRecord record, UUID roundId, UUID first, UUID second,
                                          LocalDate start, LocalDate end) {
        repository.insertStructuredRecord(record, roundId, first, second, start, end);
        return find(record.definitionId(), roundId, first, second, start, end).orElseThrow();
    }
}
