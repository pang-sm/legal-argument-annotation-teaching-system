package com.nju.lawarg.identity.api;

import com.nju.lawarg.common.port.UserDirectoryPort;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.domain.RoleCode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.List;

@RestController
@RequestMapping("/api/v1/directory")
public class DirectoryController {
    private final AuthorizationPolicy auth;
    private final UserDirectoryPort users;

    public DirectoryController(AuthorizationPolicy auth, UserDirectoryPort users) {
        this.auth = auth;
        this.users = users;
    }

    @GetMapping("/users")
    public List<UserAdminController.AssignableUser> users(@RequestParam(required = false) String role) {
        var actor = auth.requireRole(RoleCode.CREATOR, RoleCode.TEACHER);
        String wanted = UserAdminController.requireAssignableRole(actor, role).name();
        return users.findAll().stream()
                .filter(user -> user.active() && user.roles().contains(wanted))
                .map(user -> new UserAdminController.AssignableUser(user.id(), user.displayName(), wanted))
                .sorted(Comparator.comparing(UserAdminController.AssignableUser::displayName)
                        .thenComparing(UserAdminController.AssignableUser::id))
                .toList();
    }
}
