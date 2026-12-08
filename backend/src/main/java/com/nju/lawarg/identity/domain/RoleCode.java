package com.nju.lawarg.identity.domain;

import java.util.Optional;

/** 六类业务角色。角色只决定可进入的业务入口，业务归属另行校验。 */
public enum RoleCode {
    ADMIN("系统管理员"),
    CREATOR("任务创建者"),
    ANNOTATOR("标注员"),
    ADJUDICATOR("裁定者"),
    TEACHER("教师"),
    STUDENT("学生");

    private final String label;

    RoleCode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static Optional<RoleCode> parse(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        for (RoleCode code : values()) {
            if (code.name().equalsIgnoreCase(raw)) {
                return Optional.of(code);
            }
        }
        return Optional.empty();
    }

    /** 允许普通用户自助申请的角色。 */
    public boolean selfApplicable() {
        return this == STUDENT || this == ANNOTATOR;
    }
}
