package com.nju.lawarg.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CodePointsTest {

    @Test
    void countsSupplementaryCjkAsOneCodePoint() {
        String text = "甲𠀀乙"; // 𠀀 是扩展 B 区汉字，UTF-16 占两个代码单元
        assertThat(text.length()).isEqualTo(4);
        assertThat(CodePoints.length(text)).isEqualTo(3);
        assertThat(CodePoints.substring(text, 1, 2)).isEqualTo("𠀀");
        assertThat(CodePoints.substring(text, 2, 3)).isEqualTo("乙");
    }

    @Test
    void handlesEmojiAndMixedText() {
        String text = "判决⚖️生效😀。";
        int cp = CodePoints.length(text);
        String slice = CodePoints.substring(text, 2, 4);
        assertThat(slice).isEqualTo("⚖️");
        assertThat(CodePoints.toCp(text, CodePoints.toUtf16(text, cp))).isEqualTo(cp);
    }

    @Test
    void roundTripsEveryBoundary() {
        String text = "a𠀀😀中";
        for (int i = 0; i <= CodePoints.length(text); i++) {
            int utf16 = CodePoints.toUtf16(text, i);
            assertThat(CodePoints.toCp(text, utf16)).isEqualTo(i);
        }
    }

    @Test
    void rejectsInvalidRanges() {
        assertThatThrownBy(() -> CodePoints.substring("abc", 2, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CodePoints.substring("abc", 0, 9))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void normalizesNewlines() {
        assertThat(CodePoints.normalizeNewlines("a\r\nb\rc")).isEqualTo("a\nb\nc");
    }
}
