package com.nju.lawarg.common.port;

import java.util.Set;
import java.util.UUID;

/**
 * 身份的只读投影。任务、指南、教学模块通过该端口核对角色，
 * 不直接访问 identity 的账号仓库。
 */
public interface RoleQueryPort {

    Set<String> rolesOf(UUID userId);

    boolean isActive(UUID userId);

    /** Holds the active account and role stable until the calling write transaction commits. */
    boolean lockActiveRole(UUID userId, String role);
}
