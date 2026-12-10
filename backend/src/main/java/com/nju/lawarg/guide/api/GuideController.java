package com.nju.lawarg.guide.api;

import com.nju.lawarg.guide.application.GuideService;
import com.nju.lawarg.guide.domain.GuideEntry;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import com.nju.lawarg.guide.domain.GuideVersion;
import com.nju.lawarg.guide.domain.LabelDefinition;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.domain.RoleCode;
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
public class GuideController {

    public record RegisterGuideRequest(@NotBlank String versionCode, String sourceText,
                                       List<GuideService.SectionInput> sections,
                                       List<GuideService.LabelInput> labels) {
    }

    public record VersionView(String id, String versionCode, String state, String sourceHash,
                              String effectiveAt) {
    }

    public record RuleSetView(String versionId, String versionCode, List<GuideEntry> sections,
                              List<LabelDefinition> labels) {
    }

    private final AuthorizationPolicy auth;
    private final GuideService guides;

    public GuideController(AuthorizationPolicy auth, GuideService guides) {
        this.auth = auth;
        this.guides = guides;
    }

    @GetMapping("/guides")
    public List<VersionView> versions() {
        boolean canReadDraft = auth.requireAuthenticated().has(RoleCode.ADMIN);
        return guides.listVersions().stream()
                .filter(guide -> canReadDraft || !"DRAFT".equals(guide.state()))
                .map(this::view).toList();
    }

    @GetMapping("/guides/active")
    public RuleSetView active() {
        auth.requireAuthenticated();
        return ruleSetView(guides.activeRuleSet());
    }

    @GetMapping("/guides/{id}")
    public RuleSetView byId(@PathVariable UUID id) {
        boolean canReadDraft = auth.requireAuthenticated().has(RoleCode.ADMIN);
        return ruleSetView(guides.readRuleSet(id, canReadDraft));
    }

    @PostMapping("/admin/guides")
    public ResponseEntity<VersionView> register(@Valid @RequestBody RegisterGuideRequest request) {
        CurrentUser admin = auth.requireAdmin();
        GuideVersion version = guides.register(admin.userId(), request.versionCode(),
                request.sourceText(), request.sections(), request.labels());
        return ResponseEntity.status(201).body(view(version));
    }

    @PostMapping("/admin/guides/{id}/activate")
    public VersionView activate(@PathVariable UUID id) {
        CurrentUser admin = auth.requireAdmin();
        return view(guides.activate(admin.userId(), id));
    }

    private VersionView view(GuideVersion v) {
        return new VersionView(v.id().toString(), v.versionCode(), v.state(), v.sourceHash(),
                v.effectiveAt() == null ? null : v.effectiveAt().toString());
    }

    private RuleSetView ruleSetView(GuideRuleSet rs) {
        return new RuleSetView(rs.versionId().toString(), rs.versionCode(), rs.entries(), rs.labels());
    }
}
