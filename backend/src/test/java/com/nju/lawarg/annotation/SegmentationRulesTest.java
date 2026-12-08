package com.nju.lawarg.annotation;

import com.nju.lawarg.annotation.application.SegmentationService;
import com.nju.lawarg.common.ApiException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SegmentationRulesTest {

    private static SegmentationService.SpanInput span(int start, int end) {
        return new SegmentationService.SpanInput(start, end);
    }

    @Test
    void acceptsExactCoverage() {
        assertThatCode(() -> SegmentationService.validateCoverage(
                List.of(span(0, 5), span(5, 12)), 12)).doesNotThrowAnyException();
    }

    @Test
    void rejectsGap() {
        assertThatThrownBy(() -> SegmentationService.validateCoverage(
                List.of(span(0, 5), span(6, 12)), 12))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("空隙");
    }

    @Test
    void rejectsOverlap() {
        assertThatThrownBy(() -> SegmentationService.validateCoverage(
                List.of(span(0, 6), span(5, 12)), 12))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("重叠");
    }

    @Test
    void rejectsIncompleteCoverage() {
        assertThatThrownBy(() -> SegmentationService.validateCoverage(
                List.of(span(0, 5)), 12))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("完整覆盖");
    }

    @Test
    void rejectsEmptyAndInvertedSpans() {
        assertThatThrownBy(() -> SegmentationService.validateCoverage(List.of(), 5))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> SegmentationService.validateCoverage(
                List.of(span(3, 3), span(3, 5)), 5))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void boundaryAgreementIsStrictJaccardOverBoundaries() {
        BigDecimal identical = SegmentationService.boundaryAgreement(
                List.of(List.of(0, 10, 20), List.of(0, 10, 20)));
        assertThat(identical).isEqualByComparingTo("1.000000");

        BigDecimal partial = SegmentationService.boundaryAgreement(
                List.of(List.of(0, 10, 20), List.of(0, 10, 25)));
        assertThat(partial).isEqualByComparingTo("0.500000");

        BigDecimal threeWay = SegmentationService.boundaryAgreement(
                List.of(List.of(0, 10, 20), List.of(0, 10, 20), List.of(0, 5, 10, 20)));
        assertThat(threeWay).isBetween(new BigDecimal("0.83"), new BigDecimal("0.84"));
    }
}
