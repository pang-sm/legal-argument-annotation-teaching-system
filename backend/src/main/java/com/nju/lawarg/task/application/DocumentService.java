package com.nju.lawarg.task.application;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.CodePoints;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.common.OperationReceipts;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.identity.domain.RoleCode;
import org.springframework.transaction.annotation.Isolation;
import com.nju.lawarg.common.port.FileStore;
import com.nju.lawarg.common.port.ScopeReadPort.RedactionEvidence;
import com.nju.lawarg.identity.application.AuthorizationPolicy;
import com.nju.lawarg.identity.application.CurrentUser;
import com.nju.lawarg.task.domain.CaseDocument;
import com.nju.lawarg.task.domain.CaseMetadata;
import com.nju.lawarg.task.domain.DocumentRevision;
import com.nju.lawarg.task.domain.ReasonScope;
import com.nju.lawarg.task.infrastructure.DocumentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class DocumentService {

    public record ImportResult(UUID documentId, UUID revisionId, String title, String documentType,
                               boolean answerPublic, String frozenText, int textLengthCp,
                               int revisionNo, String parseNote, List<String> warnings,
                               int candidateStartCp, int candidateEndCp, String candidateBasis) {
    }

    private final AuthorizationPolicy auth;
    private final DocumentRepository documents;
    private final List<DocumentParser> parsers;
    private final ReasonRangeDetector detector;
    private final FileStore fileStore;
    private final OperationReceipts receipts;

    public DocumentService(AuthorizationPolicy auth, DocumentRepository documents,
                           List<DocumentParser> parsers, ReasonRangeDetector detector, FileStore fileStore, OperationReceipts receipts) {
        this.auth = auth;
        this.documents = documents;
        this.parsers = parsers;
        this.detector = detector;
        this.fileStore = fileStore;
        this.receipts = receipts;
    }

    @Transactional
    public ImportResult importDocument(String documentType, String title, boolean answerPublic,
                                       String sourceUri, CaseMetadata metadata, byte[] fileBytes, String filename,
                                       String mediaType, String pastedText, String redactionScope,
                                       String redactionNote, UUID operationId) {
        CurrentUser user = auth.requireAuthenticated();
        requireCreatorRole();
        if (!List.of("ORDINARY", "GUIDING", "REFERENCE").contains(documentType)) {
            throw ApiException.invalid(ErrorCodes.INVALID_DOCUMENT_TYPE, "文书类别只能为普通判决、指导性案例或参考案例");
        }

        String origin = sourceUri == null || sourceUri.isBlank() ? null : sourceUri.trim();
        if (origin != null) {
            try {
                if (origin.length() > 2048 || !URI.create(origin).isAbsolute()) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException e) {
                throw ApiException.unprocessable("INVALID_SOURCE_URI", "文书来源须填写有效的绝对 URI");
            }
        }

        String normalizedText = pastedText == null ? null : CodePoints.normalizeNewlines(pastedText);
        RedactionInput redaction = redactionInput(redactionScope, redactionNote);
        var payload = new ImportRequest(documentType, title == null ? null : title.trim(), answerPublic,
                origin, metadata, fileBytes == null ? null : Hashes.sha256(fileBytes), filename, mediaType, normalizedText, redaction);
        var key = new OperationReceipts.Key(user.userId(), "DOCUMENT_IMPORT", OperationReceipts.CREATION_SCOPE, operationId);
        String hash = OperationReceipts.requestHash(payload);
        receipts.lock(key);
        var replay = receipts.replay(key, hash, ImportResult.class);
        if (replay.isPresent()) return replay.get();

        DocumentParser.ParsedText parsed;
        UUID fileId = null;
        if (fileBytes != null && fileBytes.length > 0) {
            DocumentParser parser = parsers.stream()
                    .filter(p -> p.supports(filename, mediaType))
                    .findFirst()
                    .orElseThrow(() -> ApiException.unsupportedMedia("仅支持 TXT、DOCX 与含文本层的 PDF"));
            parsed = parser.parse(fileBytes, filename);
            fileId = fileStore.store(fileBytes, filename == null ? "upload" : filename,
                    mediaType == null ? "application/octet-stream" : mediaType, user.userId()).id();
        } else if (pastedText != null && !pastedText.isBlank()) {
            String normalized = CodePoints.normalizeNewlines(pastedText);
            parsed = new DocumentParser.ParsedText(normalized, "粘贴文本", List.of());
        } else {
            throw ApiException.unprocessable(ErrorCodes.EMPTY_DOCUMENT, "请上传文件或粘贴文书正文");
        }

        String frozen = parsed.text();
        if (frozen.isBlank()) {
            throw ApiException.unprocessable(ErrorCodes.EMPTY_DOCUMENT, "文书正文为空");
        }

        UUID documentId = UUID.randomUUID();
        CaseDocument document = new CaseDocument(documentId, documentType,
                title == null || title.isBlank() ? "未命名文书" : title.trim(),
                origin, answerPublic, user.userId(), Instant.now());
        documents.insertDocument(document);
        documents.insertMetadata(documentId, documentType, metadata == null ? CaseMetadata.empty() : metadata);

        UUID revisionId = UUID.randomUUID();
        DocumentRevision revision = new DocumentRevision(revisionId, documentId, fileId, 1, frozen,
                Hashes.sha256(frozen), parsed.parseNote(), Instant.now(), user.userId(), redaction.scope(), redaction.note());
        documents.insertRevision(revision);

        ReasonRangeDetector.Candidate candidate = detector.detect(documentType, frozen);
        List<String> warnings = new ArrayList<>(parsed.warnings());
        warnings.addAll(candidate.warnings());
        var result = new ImportResult(documentId, revisionId, document.title(), documentType, answerPublic,
                frozen, CodePoints.length(frozen), 1, parsed.parseNote(), List.copyOf(warnings),
                candidate.startCp(), candidate.endCp(), candidate.basis());
        receipts.save(key, hash, revisionId, "DOCUMENT_REVISION", result);
        return result;
    }

    private record ImportRequest(String documentType, String title, boolean answerPublic, String sourceUri,
                                 CaseMetadata metadata, String fileHash, String filename, String contentType, String text,
                                 RedactionInput redaction) {}

    private record RedactionInput(String scope, String note) {}

    private record RevisionEdit(String text, RedactionInput redaction, long expectedRevision) {}

    private RedactionInput redactionInput(String scope, String note) {
        scope = scope == null || scope.isBlank() ? null : scope.trim();
        note = note == null || note.isBlank() ? null : note.trim();
        if (scope == null && note == null) return new RedactionInput(null, null);
        if (scope == null || note == null || CodePoints.length(scope) > 1000 || CodePoints.length(note) > 2000) {
            throw ApiException.unprocessable("INVALID_REDACTION_EVIDENCE", "脱敏记录须同时填写处理范围和说明");
        }
        return new RedactionInput(scope, note);
    }

    @Transactional
    public ImportResult revise(UUID documentId, String text, String redactionScope, String redactionNote,
                               long expectedRevision, UUID operationId) {
        CurrentUser user = auth.requireRole(RoleCode.CREATOR);
        var document = documents.lockOwnedDocument(documentId, user.userId())
                .orElseThrow(() -> ApiException.notFound("文书不存在"));
        String frozen = text == null ? "" : CodePoints.normalizeNewlines(text);
        if (frozen.isBlank()) throw ApiException.unprocessable(ErrorCodes.EMPTY_DOCUMENT, "文书正文为空");
        RedactionInput redaction = redactionInput(redactionScope, redactionNote);
        var key = new OperationReceipts.Key(user.userId(), "DOCUMENT_REVISE", documentId, operationId);
        String hash = OperationReceipts.requestHash(new RevisionEdit(frozen, redaction, expectedRevision));
        receipts.lock(key);
        var replay = receipts.replay(key, hash, ImportResult.class);
        if (replay.isPresent()) return replay.get();

        int current = documents.latestRevision(documentId).orElseThrow().revisionNo();
        if (current != expectedRevision) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "文书已有新修订，请先核对", current);
        }
        var revision = new DocumentRevision(UUID.randomUUID(), documentId, null, current + 1, frozen,
                Hashes.sha256(frozen), "人工修订文本", Instant.now(), user.userId(), redaction.scope(), redaction.note());
        documents.insertRevision(revision);
        var candidate = detector.detect(document.documentType(), frozen);
        var result = new ImportResult(documentId, revision.id(), document.title(), document.documentType(),
                document.answerPublic(), frozen, CodePoints.length(frozen), revision.revisionNo(), revision.parseNote(),
                candidate.warnings(), candidate.startCp(), candidate.endCp(), candidate.basis());
        receipts.save(key, hash, revision.id(), "DOCUMENT_REVISION", result);
        return result;
    }

    public record RevisionDetail(UUID id, int revisionNo, String frozenText, String textHash, String parseNote,
                                 Instant createdAt, RedactionEvidence redaction) {}

    public RevisionDetail revisionDetail(UUID documentId, UUID revisionId) {
        var user = auth.requireAuthenticated();
        var revision = documents.findRevision(revisionId)
                .filter(item -> item.documentId().equals(documentId))
                .filter(item -> documents.findDocument(documentId).orElseThrow().createdBy().equals(user.userId()))
                .orElseThrow(() -> ApiException.notFound("文书修订不存在"));
        return new RevisionDetail(revision.id(), revision.revisionNo(), revision.frozenText(), revision.textHash(),
                revision.parseNote(), revision.createdAt(), revision.redaction());
    }

    private record ScopeConfirmation(UUID revisionId, int startCp, int endCp, long expectedRevision) {}

    /** 创建者确认裁判理由范围；自动候选不构成确认。 */
    @Transactional
    public ReasonScope confirmScope(UUID documentId, UUID revisionId, int startCp, int endCp,
                                    long expectedRevision, UUID operationId) {
        CurrentUser user = auth.requireRole(RoleCode.CREATOR);
        documents.lockOwnedDocument(documentId, user.userId())
                .orElseThrow(() -> ApiException.notFound("文书不存在"));
        DocumentRevision revision = documents.findRevision(revisionId)
                .filter(item -> item.documentId().equals(documentId))
                .orElseThrow(() -> ApiException.notFound("文书修订不存在"));
        var key = new OperationReceipts.Key(user.userId(), "DOCUMENT_SCOPE", documentId, operationId);
        var hash = OperationReceipts.requestHash(new ScopeConfirmation(revisionId, startCp, endCp, expectedRevision));
        receipts.lock(key);
        var replay = receipts.replay(key, hash, ReasonScope.class);
        if (replay.isPresent()) return replay.get();
        int current = documents.latestRevision(documentId).orElseThrow().revisionNo();
        if (expectedRevision != current) {
            throw ApiException.stale(ErrorCodes.STALE_REVISION, "文书已有新版，请刷新后确认范围", current);
        }
        if (revision.revisionNo() != current) {
            throw ApiException.conflict("OUTDATED_DOCUMENT_REVISION", "只能确认当前修订的理由范围");
        }
        int length = CodePoints.length(revision.frozenText());
        if (startCp < 0 || endCp > length || endCp <= startCp) {
            throw ApiException.unprocessable(ErrorCodes.INVALID_SCOPE, "理由范围必须是正文内非空的码点区间");
        }
        String slice = CodePoints.substring(revision.frozenText(), startCp, endCp);
        if (slice.isBlank()) {
            throw ApiException.unprocessable(ErrorCodes.INVALID_SCOPE, "理由范围不能只包含空白");
        }
        ReasonScope scope = new ReasonScope(UUID.randomUUID(), revisionId, startCp, endCp,
                user.userId(), Instant.now(), Hashes.sha256(revision.textHash() + ":" + startCp + ":" + endCp));
        documents.insertScope(scope);
        receipts.save(key, hash, scope.id(), "REASON_SCOPE", scope);
        return scope;
    }

    public DocumentRepository.ScopeContext scopeContext(UUID scopeId) {
        return documents.scopeContext(scopeId)
                .orElseThrow(() -> ApiException.notFound("理由范围不存在"));
    }

    public List<CaseDocument> mine() {
        CurrentUser user = auth.requireAuthenticated();
        return documents.documentsCreatedBy(user.userId());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<CaseDocument> list(String documentType, String keyword, PageRequest page) {
        CurrentUser user = auth.requireAuthenticated();
        if (documentType != null && !List.of("ORDINARY", "GUIDING", "REFERENCE").contains(documentType)) {
            throw ApiException.unprocessable(ErrorCodes.INVALID_DOCUMENT_TYPE, "未知文书类别");
        }
        return documents.pageVisible(user.userId(), user.roles(), documentType, keyword, page);
    }

    public record RevisionSummary(UUID id, int revisionNo, String textHash, String parseNote, Instant createdAt) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<RevisionSummary> revisions(UUID documentId, PageRequest page) {
        CurrentUser user = auth.requireAuthenticated();
        return documents.pageRevisions(documentId, user.userId(), user.roles(), page);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<ReasonScope> scopes(UUID documentId, UUID revisionId, PageRequest page) {
        CurrentUser user = auth.requireAuthenticated();
        return documents.pageScopes(documentId, revisionId, user.userId(), user.roles(), page);
    }

    public record DocumentDetail(CaseDocument document, DocumentRevision revision, CaseMetadata metadata) {
    }

    /** 只允许文书创建者本人读取正文；管理员身份不自动取得该权限。 */
    public DocumentDetail detail(UUID documentId) {
        CurrentUser user = auth.requireAuthenticated();
        CaseDocument document = documents.findDocument(documentId)
                .orElseThrow(() -> ApiException.notFound("文书不存在"));
        if (!document.createdBy().equals(user.userId())) {
            throw ApiException.notFound("文书不存在");
        }
        DocumentRevision revision = documents.latestRevision(documentId)
                .orElseThrow(() -> ApiException.notFound("文书修订不存在"));
        return new DocumentDetail(document, revision, documents.metadata(documentId, document.documentType()));
    }

    /** 管理员身份不自动取得任务创建资格。 */
    private void requireCreatorRole() {
        CurrentUser user = com.nju.lawarg.identity.application.CurrentUserHolder.require();
        if (!user.roles().contains("CREATOR")) {
            throw ApiException.forbidden("需要任务创建者角色");
        }
    }
}
