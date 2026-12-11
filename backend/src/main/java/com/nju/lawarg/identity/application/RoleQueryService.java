package com.nju.lawarg.identity.application;

import com.nju.lawarg.common.port.RoleQueryPort;
import com.nju.lawarg.identity.domain.UserAccount;
import com.nju.lawarg.identity.infrastructure.AccountRepository;
import com.nju.lawarg.identity.infrastructure.RoleGrantRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

@Service
public class RoleQueryService implements RoleQueryPort {

    private final AccountRepository accounts;
    private final RoleGrantRepository grants;

    public RoleQueryService(AccountRepository accounts, RoleGrantRepository grants) {
        this.accounts = accounts;
        this.grants = grants;
    }

    @Override
    public Set<String> rolesOf(UUID userId) {
        return grants.activeRoles(userId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockActiveRole(UUID userId, String role) {
        return accounts.lockForShare(userId).filter(UserAccount::active).isPresent()
                && grants.activeRoles(userId).contains(role);
    }

    @Override
    public boolean isActive(UUID userId) {
        return accounts.findById(userId).map(UserAccount::active).orElse(false);
    }
}
