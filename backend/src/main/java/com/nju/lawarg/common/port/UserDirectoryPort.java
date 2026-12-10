package com.nju.lawarg.common.port;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** 账号的只读投影（显示名与角色），不含口令摘要或会话信息。 */
public interface UserDirectoryPort {

    record UserSummary(UUID id, String loginName, String displayName, Set<String> roles, boolean active) {
    }

    Optional<UserSummary> find(UUID userId);

    List<UserSummary> findAll();

    Map<UUID, String> displayNames(Set<UUID> userIds);
}
