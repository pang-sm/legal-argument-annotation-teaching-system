package com.nju.lawarg.task.api;

import com.nju.lawarg.common.ErrorCodes;
import com.nju.lawarg.common.IfMatch;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;

import com.nju.lawarg.common.Json;
import com.nju.lawarg.task.application.DocumentService;
import com.nju.lawarg.task.domain.CaseDocument;
import com.nju.lawarg.task.domain.CaseMetadata;
import com.nju.lawarg.task.domain.ReasonScope;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/documents")
public class DocumentController {

    public record ScopeRequest(UUID revisionId, int startCp, int endCp) {
    }

    public record RevisionRequest(String text, String redactionScope, String redactionNote) {}

    private final DocumentService documents;

    public DocumentController(DocumentService documents) {
        this.documents = documents;
    }

    @PostMapping("/import")
    public ResponseEntity<DocumentService.ImportResult> importDocument(
            @RequestParam String documentType,
            @RequestParam(required = false) String title,
            @RequestParam(defaultValue = "false") boolean answerPublic,
            @RequestParam(required = false) String metadata,
            @RequestParam(required = false) String sourceUri,
            @RequestParam(required = false) String text,
            @RequestParam(required = false) String redactionScope,
            @RequestParam(required = false) String redactionNote,
            @RequestPart(required = false) MultipartFile file,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) throws IOException {
        byte[] bytes = file == null || file.isEmpty() ? null : file.getBytes();
        CaseMetadata meta = metadata == null || metadata.isBlank()
                ? CaseMetadata.empty() : Json.read(metadata, CaseMetadata.class);
        DocumentService.ImportResult result = documents.importDocument(documentType, title, answerPublic, sourceUri, meta,
                bytes, file == null ? null : file.getOriginalFilename(),
                file == null ? null : file.getContentType(), text, redactionScope, redactionNote, OperationReceipts.requireOperation(key));
        return ResponseEntity.status(201).eTag(Integer.toString(result.revisionNo())).body(result);
    }

    @PostMapping("/{id}/scopes")
    public ResponseEntity<ReasonScope> confirmScope(@PathVariable UUID id,
            @RequestBody ScopeRequest request,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        if (request.revisionId() == null) {
            throw com.nju.lawarg.common.ApiException.invalid(ErrorCodes.MISSING_REVISION, "缺少文书修订 ID");
        }
        long expected = IfMatch.require(ifMatch);
        var operationId = OperationReceipts.requireOperation(key);
        var result = IfMatch.precondition(() -> documents.confirmScope(id, request.revisionId(),
                request.startCp(), request.endCp(), expected, operationId));
        return ResponseEntity.status(201).eTag(Long.toString(expected)).body(result);
    }

    @GetMapping
    public PageView<CaseDocument> list(@RequestParam(required = false) String documentType,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        return documents.list(documentType, keyword, new PageRequest(page, pageSize));
    }

    @GetMapping("/{id}/revisions")
    public PageView<DocumentService.RevisionSummary> revisions(@PathVariable UUID id,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        return documents.revisions(id, new PageRequest(page, pageSize));
    }

    @GetMapping("/{id}/revisions/{revisionId}")
    public ResponseEntity<DocumentService.RevisionDetail> revision(@PathVariable UUID id, @PathVariable UUID revisionId) {
        var result = documents.revisionDetail(id, revisionId);
        return ResponseEntity.ok().eTag(Integer.toString(result.revisionNo())).body(result);
    }

    @PostMapping("/{id}/revisions")
    public ResponseEntity<DocumentService.ImportResult> revise(@PathVariable UUID id,
            @RequestBody RevisionRequest request,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        long revision = IfMatch.require(ifMatch);
        UUID operation = OperationReceipts.requireOperation(key);
        var result = IfMatch.precondition(() -> documents.revise(id, request.text(), request.redactionScope(),
                request.redactionNote(), revision, operation));
        return ResponseEntity.status(201).eTag(Integer.toString(result.revisionNo())).body(result);
    }

    @GetMapping("/{id}/scopes")
    public PageView<ReasonScope> scopes(@PathVariable UUID id, @RequestParam(required = false) UUID revisionId,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        return documents.scopes(id, revisionId, new PageRequest(page, pageSize));
    }

    @GetMapping("/mine")
    public Map<String, Object> mine() {
        List<CaseDocument> list = documents.mine();
        return Map.of("items", list);
    }

    @GetMapping("/{id}")
    public ResponseEntity<DocumentService.DocumentDetail> detail(@PathVariable UUID id) {
        var detail = documents.detail(id);
        return ResponseEntity.ok().eTag(Integer.toString(detail.revision().revisionNo())).body(detail);
    }
}
