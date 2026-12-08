package com.nju.lawarg.argument.domain;

import java.util.Optional;

public enum RelationKind {
    S("支持", true, 2, 2),
    A("反对", true, 2, 2),
    M("匹配", true, 2, 2),
    J("组合", false, 2, Integer.MAX_VALUE),
    I("同一", false, 2, Integer.MAX_VALUE);

    private final String label;
    private final boolean ordered;
    private final int minArgs;
    private final int maxArgs;

    RelationKind(String label, boolean ordered, int minArgs, int maxArgs) {
        this.label = label;
        this.ordered = ordered;
        this.minArgs = minArgs;
        this.maxArgs = maxArgs;
    }

    public String label() {
        return label;
    }

    public boolean ordered() {
        return ordered;
    }

    public int minArgs() {
        return minArgs;
    }

    public int maxArgs() {
        return maxArgs;
    }

    public static Optional<RelationKind> parse(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        for (RelationKind k : values()) {
            if (k.name().equalsIgnoreCase(raw.trim())) {
                return Optional.of(k);
            }
        }
        return Optional.empty();
    }
}
