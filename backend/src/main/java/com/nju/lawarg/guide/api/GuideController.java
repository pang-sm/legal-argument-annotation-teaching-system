package com.nju.lawarg.guide.api;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.IfMatch;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.guide.application.GuideService;
import com.nju.lawarg.guide.domain.GuideEntry;
import com.nju.lawarg.guide.domain.GuideRelationRule;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import com.nju.lawarg.guide.domain.GuideVersion;
import com.nju.lawarg.guide.domain.LabelDefinition;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.identity.domain.RoleCode;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class GuideController {
    public record VersionView(UUID id, String versionCode, String state, String sourceHash,
                              String effectiveAt, String sourceName, long revision) {
    }

    public record VersionPage(List<VersionView> items, int page, int pageSize, long total, UUID activeVersionId) {
    }

    public record RuleSetView(UUID versionId, String versionCode, List<GuideEntry> sections,
                              List<LabelDefinition> labels, List<GuideRelationRule> relationRules, long revision) {
    }

    private final AuthorizationPolicy auth;
    private final GuideService guides;

    public GuideController(AuthorizationPolicy auth, GuideService guides) {
        this.auth = auth;
        this.guides = guides;
    }

    @GetMapping("/guides")
    public VersionPage versions(@RequestParam(required = false) String versionCode,
            @RequestParam(required = false) String state, @RequestParam(defaultValue = "1") String page,
            @RequestParam(defaultValue = "20") String pageSize) {
        boolean admin = auth.requireAuthenticated().has(RoleCode.ADMIN);
        var result = guides.pageVersions(versionCode, state, admin, PageRequest.parse(page, pageSize));
        return new VersionPage(result.items().stream().map(guide -> view(guide, admin)).toList(),
                result.page(), result.pageSize(), result.total(), guides.activeVersionId());
    }

    @GetMapping("/guides/active")
    public ResponseEntity<RuleSetView> active() {
        auth.requireAuthenticated();
        return ruleSetResponse(guides.activeRuleSet());
    }

    @GetMapping("/guides/{id}")
    public ResponseEntity<RuleSetView> byId(@PathVariable UUID id) {
        boolean admin = auth.requireAuthenticated().has(RoleCode.ADMIN);
        return ruleSetResponse(guides.readRuleSet(id, admin));
    }

    @GetMapping("/guides/{id}/source")
    public ResponseEntity<byte[]> source(@PathVariable UUID id) {
        auth.requireAdmin();
        GuideService.Source source = guides.source(id);
        String disposition = ContentDisposition.attachment()
                .filename(source.metadata().originalName(), StandardCharsets.UTF_8).build().toString();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                .contentType(MediaType.parseMediaType(source.metadata().mediaType()))
                .body(source.bytes());
    }

    @GetMapping("/guides/import-template")
    public GuideService.ImportTemplate importTemplate() {
        auth.requireAdmin();
        return guides.importTemplate();
    }

    @PostMapping(value = "/guides/import-preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public GuideService.Preview preview(@RequestPart(value = "file", required = false) MultipartFile file) throws IOException {
        auth.requireAdmin();
        requireSource(file);
        return guides.preview(file.getBytes(), file.getOriginalFilename());
    }

    @PostMapping(value = {"/guides", "/admin/guides"}, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<VersionView> register(@RequestPart(value = "data", required = false) GuideService.GuideInput input,
            @RequestPart(value = "file", required = false) MultipartFile file,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) throws IOException {
        CurrentUser admin = auth.requireAdmin();
        UUID operation = OperationReceipts.requireOperation(key);
        requireSource(file);
        if (input == null) {
            throw ApiException.unprocessable("GUIDE_INCOMPLETE", "必须确认版次和结构化规则");
        }
        GuideVersion version = guides.register(admin.userId(), input, file.getBytes(), file.getOriginalFilename(),
                operation);
        return ResponseEntity.status(201).eTag(Long.toString(version.revision())).body(view(version, true));
    }

    @PostMapping({"/guides/{id}/activate", "/admin/guides/{id}/activate"})
    public ResponseEntity<VersionView> activate(@PathVariable UUID id,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        CurrentUser admin = auth.requireAdmin();
        GuideVersion version = guides.activate(admin.userId(), id, IfMatch.require(ifMatch),
                OperationReceipts.requireOperation(key));
        return ResponseEntity.ok().eTag(Long.toString(version.revision())).body(view(version, true));
    }

    private static void requireSource(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw ApiException.unprocessable("GUIDE_SOURCE_UNREADABLE", "请选择非空的指南源文件");
        }
    }

    private VersionView view(GuideVersion version, boolean admin) {
        return new VersionView(version.id(), version.versionCode(), version.state(), version.sourceHash(),
                version.effectiveAt() == null ? null : version.effectiveAt().toString(),
                admin ? guides.sourceName(version) : null, version.revision());
    }

    private ResponseEntity<RuleSetView> ruleSetResponse(GuideRuleSet rules) {
        long revision = rules.version().revision();
        return ResponseEntity.ok().eTag(Long.toString(revision)).body(new RuleSetView(
                rules.versionId(), rules.versionCode(), rules.entries(), rules.labels(),
                guides.relationRules(rules.versionId()), revision));
    }
}
