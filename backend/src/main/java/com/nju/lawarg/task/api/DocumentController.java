package com.nju.lawarg.task.api;

import com.nju.lawarg.common.ErrorCodes;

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
            @RequestPart(required = false) MultipartFile file) throws IOException {
        byte[] bytes = file == null || file.isEmpty() ? null : file.getBytes();
        CaseMetadata meta = metadata == null || metadata.isBlank()
                ? CaseMetadata.empty() : Json.read(metadata, CaseMetadata.class);
        DocumentService.ImportResult result = documents.importDocument(documentType, title, answerPublic, sourceUri, meta,
                bytes, file == null ? null : file.getOriginalFilename(),
                file == null ? null : file.getContentType(), text);
        return ResponseEntity.status(201).body(result);
    }

    @PostMapping("/{id}/scopes")
    public ResponseEntity<ReasonScope> confirmScope(@PathVariable UUID id,
                                                    @RequestBody ScopeRequest request) {
        if (request.revisionId() == null) {
            throw com.nju.lawarg.common.ApiException.invalid(ErrorCodes.MISSING_REVISION, "缺少文书修订 ID");
        }
        return ResponseEntity.status(201)
                .body(documents.confirmScope(id, request.revisionId(), request.startCp(), request.endCp()));
    }

    @GetMapping("/mine")
    public Map<String, Object> mine() {
        List<CaseDocument> list = documents.mine();
        return Map.of("items", list);
    }

    @GetMapping("/{id}")
    public DocumentService.DocumentDetail detail(@PathVariable UUID id) {
        return documents.detail(id);
    }
}
