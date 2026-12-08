package com.nju.lawarg.identity.application;

import com.nju.lawarg.identity.domain.RoleCode;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

public record CurrentUser(UUID userId, String loginName, String displayName, Set<String> roles) {

    public boolean has(RoleCode role) {
        return roles.contains(role.name());
    }

    public CurrentUser withRoles(Set<String> newRoles) {
        return new CurrentUser(userId, loginName, displayName, new LinkedHashSet<>(newRoles));
    }
}
