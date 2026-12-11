package com.nju.lawarg.annotation.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record MetricRecord(
        UUID id,
        UUID taskId,
        UUID definitionId,
        List<String> inputIds,
        String scopeHash,
        BigDecimal numerator,
        BigDecimal denominator,
        BigDecimal value,
        String evidence,
        UUID recordedBy,
        boolean confirmed,
        Instant createdAt,
        UUID basisSegVersionId,
        List<Pair> pairs,
        BigDecimal minimumValue,
        Integer pairCount) {
    public record Structured(MetricRecord record, UUID comparisonRoundId, UUID segVersionId,
                             LocalDate periodStart, LocalDate periodEnd) {}

    public record Pair(UUID leftOwnerId, UUID rightOwnerId, UUID leftProposalId, UUID rightProposalId,
                       int intersection, int union, BigDecimal value) {
    }

    /** Formal thresholds use integer evidence, independent of displayed values. */
    public boolean exceedsThreshold() {
        return pairs.size() == 1 && exceedsEightyPercent(pairs.getFirst().intersection(), pairs.getFirst().union());
    }

    public static boolean exceedsEightyPercent(int intersection, int union) {
        return union > 0 && 5L * intersection > 4L * union;
    }
}
