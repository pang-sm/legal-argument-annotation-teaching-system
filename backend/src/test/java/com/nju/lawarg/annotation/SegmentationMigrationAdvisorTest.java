package com.nju.lawarg.annotation;

import com.nju.lawarg.annotation.application.SegmentationMigrationAdvisor;
import com.nju.lawarg.annotation.domain.MetricRecord;
import com.nju.lawarg.annotation.domain.Segment;
import com.nju.lawarg.common.port.ScopeReadPort.ScopeEvidence;
import com.nju.lawarg.common.port.ScopeReadPort.ScopeView;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.nju.lawarg.annotation.application.SegmentationMigrationAdvisor.Flag.*;
import static org.assertj.core.api.Assertions.assertThat;

class SegmentationMigrationAdvisorTest {
    private static ScopeEvidence basis(UUID revision, String textHash, String scopeHash) {
        ScopeView scope = new ScopeView(UUID.randomUUID(), UUID.randomUUID(), "ORDINARY",
                "测试", false, "", 0, 12, scopeHash);
        return new ScopeEvidence(scope, revision, 1, textHash, null, Instant.EPOCH, null);
    }

    private static Segment span(int from, int to) {
        return new Segment(UUID.randomUUID(), UUID.randomUUID(), 1, from, to, "");
    }

    @Test
    void classifiesAllPositiveOverlapsAndBothUnmatchedSides() {
        var basis = basis(UUID.randomUUID(), "text", "scope");
        var old = List.of(span(0, 1), span(1, 3), span(3, 5), span(5, 7), span(7, 8), span(9, 12));
        var next = List.of(span(0, 1), span(1, 2), span(2, 4), span(4, 5), span(5, 6), span(8, 9), span(10, 11));
        var advice = SegmentationMigrationAdvisor.compare(UUID.randomUUID(), UUID.randomUUID(), basis, basis, old, next);
        assertThat(advice.requiresAlignment()).isFalse();
        assertThat(advice.entries()).extracting(SegmentationMigrationAdvisor.Entry::flags)
                .containsExactly(List.of(EXACT), List.of(SPLIT, MERGE), List.of(SPLIT, MERGE),
                        List.of(OVERLAP), List.of(UNMATCHED), List.of(OVERLAP));
        var both = advice.entries().get(1).candidates().get(1);
        assertThat(both.flags()).containsExactly(SPLIT, MERGE);
        assertThat(both.overlapCp()).isEqualTo(1);
        assertThat(both.oldCoverage()).isEqualByComparingTo("0.5");
        assertThat(both.newCoverage()).isEqualByComparingTo("0.5");
        assertThat(both.iou()).isEqualByComparingTo("0.333333333333");
        assertThat(advice.unmatchedNewSegmentIds()).containsExactly(next.get(5).id());
    }

    @Test
    void originalRevisionOrScopeChangeNeverReusesIdenticalOffsets() {
        UUID revision = UUID.randomUUID();
        var original = basis(revision, "text", "scope");
        for (var changed : List.of(basis(UUID.randomUUID(), "text", "scope"),
                basis(revision, "changed text", "scope"), basis(revision, "text", "changed scope"))) {
            var advice = SegmentationMigrationAdvisor.compare(UUID.randomUUID(), UUID.randomUUID(),
                    original, changed, List.of(span(1, 3)), List.of(span(1, 3)));
            assertThat(advice.requiresAlignment()).isTrue();
            assertThat(advice.code()).isEqualTo("NEEDS_ALIGNMENT");
            assertThat(advice.entries()).isEmpty();
            assertThat(advice.unmatchedNewSegmentIds()).isEmpty();
        }
    }

    @Test
    void comparesTheExactFractionEvenWhenDisplayedValueRoundsToPointEight() {
        assertThat(MetricRecord.exceedsEightyPercent(4, 5)).isFalse();
        assertThat(MetricRecord.exceedsEightyPercent(8000001, 10000000)).isTrue();
        assertThat(MetricRecord.exceedsEightyPercent(7999999, 10000000)).isFalse();
        assertThat(MetricRecord.exceedsEightyPercent(0, 0)).isFalse();
        assertThat(MetricRecord.exceedsEightyPercent(Integer.MAX_VALUE, Integer.MAX_VALUE)).isTrue();
    }
}
