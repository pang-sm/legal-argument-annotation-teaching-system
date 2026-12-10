package com.nju.lawarg.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class ConditionalWriteTest {
    @Test
    void missingIfMatchRequiresPreconditionAndMalformedValueIsBadRequest() {
        assertThatExceptionOfType(ApiException.class).isThrownBy(() -> IfMatch.parse(null))
                .satisfies(e -> assertThat(e.status().value()).isEqualTo(428));
        assertThatExceptionOfType(ApiException.class).isThrownBy(() -> IfMatch.parse("\"1,2\""))
                .satisfies(e -> assertThat(e.status().value()).isEqualTo(400));
        assertThat(IfMatch.parse("\"2\"")).isEqualTo(2);
    }
}
