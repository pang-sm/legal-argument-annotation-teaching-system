package com.nju.lawarg.identity.application;

import java.util.Optional;
import java.util.UUID;

/** 当前请求命中的服务端会话 ID，用于签发与会话绑定的 CSRF 令牌。 */
public final class CurrentSession {

    private static final ThreadLocal<UUID> CURRENT = new ThreadLocal<>();

    private CurrentSession() {
    }

    public static void set(UUID sessionId) {
        CURRENT.set(sessionId);
    }

    public static Optional<UUID> get() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static void clear() {
        CURRENT.remove();
    }
}
