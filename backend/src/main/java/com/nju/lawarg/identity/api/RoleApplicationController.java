package com.nju.lawarg.identity.api;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.nju.lawarg.common.ApiException;
import java.util.Set;
import com.nju.lawarg.common.IfMatch;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.application.RoleAdministrationService;
import com.nju.lawarg.identity.domain.RoleApplication;
import com.nju.lawarg.identity.domain.RoleCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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

    public record AdminApplication(@JsonUnwrapped RoleApplication application, String applicantName,
                                   Set<String> applicantRoles) {
    }

    private final AuthorizationPolicy auth;
    private final RoleAdministrationService administration;

    public RoleApplicationController(AuthorizationPolicy auth, RoleAdministrationService administration) {
        this.auth = auth;
        this.administration = administration;
    }

    @PostMapping("/role-applications")
    public ResponseEntity<RoleApplication> apply(@Valid @RequestBody ApplyRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        CurrentUser user = auth.requireAuthenticated();
        RoleApplication app = administration.apply(user.userId(), request.requestedRole(), request.reason(),
                OperationReceipts.requireOperation(key));
        return ResponseEntity.status(201).eTag(Long.toString(app.revision())).body(app);
    }

    @GetMapping("/role-applications")
    public PageView<?> list(@RequestParam(required = false) UUID userId,
            @RequestParam(required = false) String state, @RequestParam(required = false) String requestedRole,
            @RequestParam(defaultValue = "1") String page, @RequestParam(defaultValue = "20") String pageSize) {
        CurrentUser user = auth.requireAuthenticated();
        PageRequest pagination = PageRequest.parse(page, pageSize);
        if (user.has(RoleCode.ADMIN)) {
            PageView<RoleApplication> applications = administration.list(userId, state, requestedRole, pagination);
            return PageView.of(pagination, applications.items().stream().map(this::adminApplication).toList(),
                    applications.total());
        }
        if (userId != null && !userId.equals(user.userId())) {
            return PageView.of(pagination, List.of(), 0);
        }
        return administration.list(user.userId(), state, requestedRole, pagination);
    }

    private AdminApplication adminApplication(RoleApplication application) {
        var applicant = administration.applicant(application.userId());
        return new AdminApplication(application, applicant.name(), applicant.roles());
    }

    @GetMapping("/role-applications/{id}")
    public ResponseEntity<RoleApplication> detail(@PathVariable UUID id) {
        CurrentUser user = auth.requireAuthenticated();
        RoleApplication app = administration.find(id);
        if (!user.has(RoleCode.ADMIN) && !user.userId().equals(app.userId())) {
            throw ApiException.notFound("申请不存在");
        }
        return ResponseEntity.ok().eTag(Long.toString(app.revision())).body(app);
    }

    @GetMapping("/role-applications/me")
    public List<RoleApplication> mine() {
        return administration.mine(auth.requireAuthenticated().userId());
    }

    @GetMapping("/admin/role-applications")
    public List<RoleApplication> pending() {
        auth.requireAdmin();
        return administration.list(null, "PENDING", null, new PageRequest(1, 100)).items();
    }

    @PostMapping({"/role-applications/{id}/decision", "/admin/role-applications/{id}/decision"})
    public ResponseEntity<RoleApplication> decide(@PathVariable UUID id, @Valid @RequestBody DecisionRequest request,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        CurrentUser admin = auth.requireAdmin();
        RoleApplication app = administration.decide(id, request.decision(), admin.userId(),
                IfMatch.require(ifMatch), OperationReceipts.requireOperation(key));
        return ResponseEntity.ok().eTag(Long.toString(app.revision())).body(app);
    }
}
