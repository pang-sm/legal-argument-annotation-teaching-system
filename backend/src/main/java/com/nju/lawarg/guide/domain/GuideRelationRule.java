package com.nju.lawarg.guide.domain;

/** The rule shape matches the relation grammar used by the annotation engine. */
public record GuideRelationRule(String code, boolean ordered, int minimumArguments, Integer maximumArguments,
                                String definition) {
}
