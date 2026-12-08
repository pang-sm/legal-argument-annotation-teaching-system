package com.nju.lawarg.identity.api;

import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.application.RoleAdministrationService;
import com.nju.lawarg.identity.domain.RoleApplication;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class RoleApplicationController {

    public record ApplyRequest(@NotBlank String requestedRole, String reason) {
    }

    public record DecisionRequest(@NotBlank String decision) {
    }

    private final AuthorizationPolicy auth;
    private final RoleAdministrationService administration;

    public RoleApplicationController(AuthorizationPolicy auth, RoleAdministrationService administration) {
        this.auth = auth;
        this.administration = administration;
    }

    @PostMapping("/role-applications")
    public ResponseEntity<RoleApplication> apply(@Valid @RequestBody ApplyRequest request) {
        CurrentUser user = auth.requireAuthenticated();
        return ResponseEntity.status(201)
                .body(administration.apply(user.userId(), request.requestedRole(), request.reason()));
    }

    @GetMapping("/role-applications/me")
    public List<RoleApplication> mine() {
        CurrentUser user = auth.requireAuthenticated();
        return administration.mine(user.userId());
    }

    @GetMapping("/admin/role-applications")
    public List<RoleApplication> pending() {
        auth.requireAdmin();
        return administration.pending();
    }

    @PostMapping("/admin/role-applications/{id}/decision")
    public ResponseEntity<RoleApplication> decide(@PathVariable UUID id,
                                                  @Valid @RequestBody DecisionRequest request) {
        CurrentUser admin = auth.requireAdmin();
        return ResponseEntity.ok(administration.decide(id, request.decision(), admin.userId()));
    }
}
