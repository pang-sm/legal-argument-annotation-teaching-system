package com.nju.lawarg.argument.application;

import com.nju.lawarg.argument.domain.NormalizedRelations;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public record ValidationResult(
        NormalizedRelations normalized,
        List<Issue> errors,
        List<Issue> warnings) {

    /** 阻断错误定位到字段、节点或片段；警告附指南节号。 */
    public record Issue(String code, String message, String path, String objectId, String guideSection) {
        public Map<String, Object> toDetails() {
            Map<String, Object> d = new java.util.LinkedHashMap<>();
            d.put("code", code);
            d.put("message", message);
            if (path != null) {
                d.put("path", path);
            }
            if (objectId != null) {
                d.put("objectId", objectId);
            }
            if (guideSection != null) {
                d.put("guideSection", guideSection);
            }
            return d;
        }
    }

    public boolean ok() {
        return errors.isEmpty();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final List<Issue> errors = new ArrayList<>();
        private final List<Issue> warnings = new ArrayList<>();

        public Builder error(String code, String message, String path, String objectId, String section) {
            errors.add(new Issue(code, message, path, objectId, section));
            return this;
        }

        public Builder warn(String code, String message, String path, String objectId, String section) {
            warnings.add(new Issue(code, message, path, objectId, section));
            return this;
        }

        public ValidationResult build(NormalizedRelations normalized) {
            return new ValidationResult(normalized, List.copyOf(errors), List.copyOf(warnings));
        }
    }
}
