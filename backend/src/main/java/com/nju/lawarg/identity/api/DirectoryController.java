package com.nju.lawarg.identity.api;

import com.nju.lawarg.common.port.UserDirectoryPort;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.domain.RoleCode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;

/**
 * 人员选择用的账号目录：只返回稳定 id、显示名与角色，
 * 用于任务分配与教学成员选择，不包含任何业务数据。
 */
@RestController
@RequestMapping("/api/v1/directory")
public class DirectoryController {

    public record DirectoryUser(String id, String loginName, String displayName, Set<String> roles) {
    }

    private final AuthorizationPolicy auth;
    private final UserDirectoryPort users;

    public DirectoryController(AuthorizationPolicy auth, UserDirectoryPort users) {
        this.auth = auth;
        this.users = users;
    }

    @GetMapping("/users")
    public List<DirectoryUser> users(@RequestParam(required = false) String role) {
        CurrentUser current = auth.requireRole(RoleCode.CREATOR, RoleCode.TEACHER, RoleCode.ADMIN,
                RoleCode.ADJUDICATOR);
        String wanted = role == null ? null : role.toUpperCase();
        return users.findAll().stream()
                .filter(UserDirectoryPort.UserSummary::active)
                .filter(u -> wanted == null || u.roles().contains(wanted))
                .map(u -> new DirectoryUser(u.id().toString(), u.loginName(), u.displayName(), u.roles()))
                .sorted(java.util.Comparator.comparing(DirectoryUser::displayName))
                .toList();
    }
}
