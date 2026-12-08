package com.nju.lawarg.identity.domain;

import java.util.Set;

/** 账号与其当前有效角色的组合视图，仅用于授权与前端入口展示。 */
public record AccountWithRoles(UserAccount account, Set<String> roles) {

    public boolean has(String role) {
        return roles.contains(role);
    }
}
