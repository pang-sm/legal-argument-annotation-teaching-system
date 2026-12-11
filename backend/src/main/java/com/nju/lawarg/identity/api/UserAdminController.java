package com.nju.lawarg.identity.api;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.IfMatch;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.identity.application.AccountAdministrationService;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.domain.RoleCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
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

    public record AssignableUser(UUID id, String displayName, String role) {
    }

    private final AuthorizationPolicy auth;
    private final AccountAdministrationService administration;

    public UserAdminController(AuthorizationPolicy auth, AccountAdministrationService administration) {
        this.auth = auth;
        this.administration = administration;
    }

    @GetMapping("/users")
    public PageView<?> list(@RequestParam(required = false) String keyword,
            @RequestParam(required = false) String role, @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") String page, @RequestParam(defaultValue = "20") String pageSize) {
        CurrentUser user = auth.requireRole(RoleCode.ADMIN, RoleCode.CREATOR, RoleCode.TEACHER);
        PageRequest pagination = PageRequest.parse(page, pageSize);
        if (user.has(RoleCode.ADMIN)) {
            return administration.list(keyword, role, status, pagination);
        }
        RoleCode requested = requireAssignableRole(user, role);
        if (status != null && !"ACTIVE".equalsIgnoreCase(status)) {
            if (!"DISABLED".equalsIgnoreCase(status)) {
                throw ApiException.unprocessable("INVALID_STATUS", "状态只能为 ACTIVE 或 DISABLED");
            }
            return PageView.of(pagination, List.of(), 0);
        }
        var matches = administration.listAssignable(keyword, requested.name(), pagination);
        return PageView.of(pagination, matches.items().stream()
                .map(account -> new AssignableUser(account.id(), account.displayName(), requested.name())).toList(),
                matches.total());
    }

    static RoleCode requireAssignableRole(CurrentUser user, String role) {
        RoleCode requested = RoleCode.parse(role).orElseThrow(() -> ApiException.forbidden("请选择可分配角色"));
        boolean allowed = (user.has(RoleCode.CREATOR) && Set.of(RoleCode.ANNOTATOR, RoleCode.ADJUDICATOR).contains(requested))
                || (user.has(RoleCode.TEACHER) && Set.of(RoleCode.STUDENT, RoleCode.ANNOTATOR).contains(requested));
        if (!allowed) {
            throw ApiException.forbidden("当前角色不能查阅所选分配名单");
        }
        return requested;
    }

    @GetMapping("/admin/users")
    public List<AccountAdministrationService.UserView> legacyList() {
        auth.requireAdmin();
        return administration.list(null, null, null, new PageRequest(1, 100)).items();
    }

    @GetMapping("/users/{id}")
    public ResponseEntity<AccountAdministrationService.UserView> detail(@PathVariable UUID id) {
        auth.requireAdmin();
        return accountResponse(administration.detail(id));
    }

    @PostMapping({"/users", "/admin/users"})
    public ResponseEntity<AccountAdministrationService.CreatedUser> create(@Valid @RequestBody CreateUserRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        CurrentUser admin = auth.requireAdmin();
        var account = administration.create(admin.userId(), request.loginName(), request.displayName(),
                request.password(), request.roles(), OperationReceipts.requireOperation(key));
        return ResponseEntity.status(201).eTag(Long.toString(account.revision())).body(account);
    }

    @PatchMapping({"/users/{id}/status", "/admin/users/{id}/status"})
    public ResponseEntity<AccountAdministrationService.UserView> setStatus(@PathVariable UUID id,
            @Valid @RequestBody StatusRequest request,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        CurrentUser admin = auth.requireAdmin();
        return accountResponse(administration.setStatus(admin.userId(), id, request.status(),
                IfMatch.require(ifMatch), OperationReceipts.requireOperation(key)));
    }

    @PostMapping({"/users/{id}/password-reset", "/admin/users/{id}/password-reset"})
    public ResponseEntity<Void> resetPassword(@PathVariable UUID id, @Valid @RequestBody PasswordResetRequest request,
            @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        CurrentUser admin = auth.requireAdmin();
        long revision = administration.resetPassword(admin.userId(), id, request.password(), IfMatch.require(ifMatch));
        return ResponseEntity.noContent().eTag(Long.toString(revision)).build();
    }

    @PatchMapping({"/users/{id}/roles", "/admin/users/{id}/roles"})
    public ResponseEntity<AccountAdministrationService.UserView> changeRoles(@PathVariable UUID id,
            @RequestBody RolesRequest request, @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        CurrentUser admin = auth.requireAdmin();
        return accountResponse(administration.changeRoles(admin.userId(), id, request.grant(), request.revoke(),
                IfMatch.require(ifMatch), OperationReceipts.requireOperation(key)));
    }

    private ResponseEntity<AccountAdministrationService.UserView> accountResponse(
            AccountAdministrationService.UserView result) {
        return ResponseEntity.ok().eTag(Long.toString(result.revision())).body(result);
    }
}
