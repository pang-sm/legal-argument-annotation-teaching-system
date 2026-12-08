package com.nju.lawarg.guide.domain;

import java.util.UUID;

public record GuideEntry(
        UUID id,
        UUID guideVersionId,
        String sectionKey,
        String title,
        String body,
        String exampleRef,
        int ordinal) {
}
