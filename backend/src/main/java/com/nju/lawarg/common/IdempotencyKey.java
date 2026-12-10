package com.nju.lawarg.common;

import java.util.UUID;

/** Parses the operation header while retaining the legacy request field. */
public final class IdempotencyKey {
    private IdempotencyKey() {}

    public static UUID resolve(String header, UUID legacy) {
        if (header == null) {
            if (legacy != null) return legacy;
            throw ApiException.invalid(ErrorCodes.MISSING_OPERATION_ID, "请求必须携带 Idempotency-Key");
        }
        UUID key;
        try {
            key = UUID.fromString(header);
            if (!key.toString().equalsIgnoreCase(header)) throw new IllegalArgumentException();
        } catch (IllegalArgumentException invalid) {
            throw ApiException.badRequest("Idempotency-Key 必须是 UUID");
        }
        if (legacy != null && !legacy.equals(key)) {
            throw ApiException.badRequest("Idempotency-Key 与 operationId 不一致");
        }
        return key;
    }
}
