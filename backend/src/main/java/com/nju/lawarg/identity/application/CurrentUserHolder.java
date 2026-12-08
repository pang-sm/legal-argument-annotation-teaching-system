package com.nju.lawarg.identity.application;

import java.util.Optional;

/**
 * 当前请求的可信身份。只能由服务端会话过滤器写入，
 * 禁止从请求体接受 ownerId 作为本人身份。
 */
public final class CurrentUserHolder {

    private static final ThreadLocal<CurrentUser> CURRENT = new ThreadLocal<>();

    private CurrentUserHolder() {
    }

    public static void set(CurrentUser user) {
        CURRENT.set(user);
    }

    public static Optional<CurrentUser> get() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static CurrentUser require() {
        CurrentUser user = CURRENT.get();
        if (user == null) {
            throw com.nju.lawarg.common.ApiException.unauthorized("请先登录");
        }
        return user;
    }

    public static void clear() {
        CURRENT.remove();
    }
}
