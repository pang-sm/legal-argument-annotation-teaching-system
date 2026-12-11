package com.nju.lawarg.task.application;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.CodePoints;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.common.port.FileStore;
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

    public DocumentService(AuthorizationPolicy auth, DocumentRepository documents,
                           List<DocumentParser> parsers, ReasonRangeDetector detector, FileStore fileStore) {
        this.auth = auth;
        this.documents = documents;
        this.parsers = parsers;
        this.detector = detector;
        this.fileStore = fileStore;
    }

    @Transactional
    public ImportResult importDocument(String documentType, String title, boolean answerPublic,
                                       String sourceUri, CaseMetadata metadata, byte[] fileBytes, String filename,
                                       String mediaType, String pastedText) {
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
                Hashes.sha256(frozen), parsed.parseNote(), Instant.now());
        documents.insertRevision(revision);

        ReasonRangeDetector.Candidate candidate = detector.detect(documentType, frozen);
        List<String> warnings = new ArrayList<>(parsed.warnings());
        warnings.addAll(candidate.warnings());
        return new ImportResult(documentId, revisionId, document.title(), documentType, answerPublic,
                frozen, CodePoints.length(frozen), 1, parsed.parseNote(), List.copyOf(warnings),
                candidate.startCp(), candidate.endCp(), candidate.basis());
    }

    /** 创建者确认裁判理由范围；自动候选不构成确认。 */
    @Transactional
    public ReasonScope confirmScope(UUID revisionId, int startCp, int endCp) {
        return confirmScope(null, revisionId, startCp, endCp);
    }

    @Transactional
    public ReasonScope confirmScope(UUID documentId, UUID revisionId, int startCp, int endCp) {
        CurrentUser user = auth.requireAuthenticated();
        requireCreatorRole();
        DocumentRevision revision = documents.findRevision(revisionId)
                .orElseThrow(() -> ApiException.notFound("文书修订不存在"));
        CaseDocument document = documents.findDocument(revision.documentId())
                .orElseThrow(() -> ApiException.notFound("文书不存在"));
        if (!document.createdBy().equals(user.userId())
                || (documentId != null && !documentId.equals(revision.documentId()))) {
            throw ApiException.notFound("文书修订不存在");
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
