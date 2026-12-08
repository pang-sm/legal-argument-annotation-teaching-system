package com.nju.lawarg.identity.api;

import com.nju.lawarg.identity.application.AccountAdministrationService;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.domain.UserAccount;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/users")
public class UserAdminController {

    public record CreateUserRequest(@NotBlank String loginName, @NotBlank String displayName,
                                    @NotBlank String password, Set<String> roles) {
    }

    public record StatusRequest(@NotBlank String status) {
    }

    public record PasswordResetRequest(@NotBlank String password) {
    }

    public record RolesRequest(Set<String> grant, Set<String> revoke) {
    }

    private final AuthorizationPolicy auth;
    private final AccountAdministrationService administration;

    public UserAdminController(AuthorizationPolicy auth, AccountAdministrationService administration) {
        this.auth = auth;
        this.administration = administration;
    }

    @GetMapping
    public List<AccountAdministrationService.UserView> list() {
        auth.requireAdmin();
        return administration.list();
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@Valid @RequestBody CreateUserRequest request) {
        CurrentUser admin = auth.requireAdmin();
        UserAccount account = administration.create(admin.userId(), request.loginName(),
                request.displayName(), request.password(), request.roles());
        return ResponseEntity.status(201).body(Map.of(
                "userId", account.id().toString(),
                "loginName", account.loginName(),
                "displayName", account.displayName()));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<Void> setStatus(@PathVariable UUID id, @Valid @RequestBody StatusRequest request) {
        CurrentUser admin = auth.requireAdmin();
        administration.setStatus(admin.userId(), id, request.status());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/password-reset")
    public ResponseEntity<Void> resetPassword(@PathVariable UUID id,
                                              @Valid @RequestBody PasswordResetRequest request) {
        CurrentUser admin = auth.requireAdmin();
        administration.resetPassword(admin.userId(), id, request.password());
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{id}/roles")
    public ResponseEntity<Void> changeRoles(@PathVariable UUID id, @RequestBody RolesRequest request) {
        CurrentUser admin = auth.requireAdmin();
        administration.changeRoles(admin.userId(), id,
                request.grant() == null ? Set.of() : request.grant(),
                request.revoke() == null ? Set.of() : request.revoke());
        return ResponseEntity.noContent().build();
    }
}
