package com.nju.lawarg.identity.application;

import com.nju.lawarg.common.port.UserDirectoryPort;
import com.nju.lawarg.identity.domain.UserAccount;
import com.nju.lawarg.identity.infrastructure.AccountRepository;
import com.nju.lawarg.identity.infrastructure.RoleGrantRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class UserDirectoryService implements UserDirectoryPort {

    private final AccountRepository accounts;
    private final RoleGrantRepository grants;

    public UserDirectoryService(AccountRepository accounts, RoleGrantRepository grants) {
        this.accounts = accounts;
        this.grants = grants;
    }

    @Override
    public Optional<UserSummary> find(UUID userId) {
        return accounts.findById(userId).map(this::toSummary);
    }

    @Override
    public List<UserSummary> findAll() {
        var rolesById = grants.activeRolesAll();
        return accounts.findAll().stream()
                .map(a -> new UserSummary(a.id(), a.loginName(), a.displayName(),
                        rolesById.getOrDefault(a.id(), Set.of()), a.active()))
                .toList();
    }

    @Override
    public Map<UUID, String> displayNames(Set<UUID> userIds) {
        return accounts.displayNames(userIds);
    }

    private UserSummary toSummary(UserAccount a) {
        return new UserSummary(a.id(), a.loginName(), a.displayName(),
                grants.activeRoles(a.id()), a.active());
    }
}
