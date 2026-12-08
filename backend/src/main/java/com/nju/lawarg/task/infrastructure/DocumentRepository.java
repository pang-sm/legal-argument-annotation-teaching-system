package com.nju.lawarg.task.infrastructure;

import com.nju.lawarg.task.domain.CaseDocument;
import com.nju.lawarg.task.domain.CaseMetadata;
import com.nju.lawarg.task.domain.DocumentRevision;
import com.nju.lawarg.task.domain.ReasonScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class DocumentRepository {

    public record ScopeContext(CaseDocument document, DocumentRevision revision, ReasonScope scope) {
    }

    private static final RowMapper<CaseDocument> DOC_MAPPER = (rs, i) -> new CaseDocument(
            rs.getObject("id", UUID.class),
            rs.getString("document_type"),
            rs.getString("title"),
            rs.getString("source_uri"),
            rs.getBoolean("answer_public"),
            rs.getObject("created_by", UUID.class),
            rs.getTimestamp("created_at").toInstant());

    private static final RowMapper<DocumentRevision> REV_MAPPER = (rs, i) -> new DocumentRevision(
            rs.getObject("id", UUID.class),
            rs.getObject("document_id", UUID.class),
            rs.getObject("source_file_id", UUID.class),
            rs.getInt("revision_no"),
            rs.getString("frozen_text"),
            rs.getString("text_hash"),
            rs.getString("parse_note"),
            rs.getTimestamp("created_at").toInstant());

    private static final RowMapper<ReasonScope> SCOPE_MAPPER = (rs, i) -> new ReasonScope(
            rs.getObject("id", UUID.class),
            rs.getObject("document_revision_id", UUID.class),
            rs.getInt("start_cp"),
            rs.getInt("end_cp"),
            rs.getObject("confirmed_by", UUID.class),
            rs.getTimestamp("confirmed_at").toInstant(),
            rs.getString("scope_hash"));

    private final JdbcTemplate jdbc;

    public DocumentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insertDocument(CaseDocument d) {
        jdbc.update("""
                insert into case_document (id, document_type, title, source_uri, answer_public, created_by)
                values (?, ?, ?, ?, ?, ?)
                """, d.id(), d.documentType(), d.title(), d.sourceUri(), d.answerPublic(), d.createdBy());
    }

    public void insertMetadata(UUID documentId, String type, CaseMetadata m) {
        switch (type) {
            case "ORDINARY" -> jdbc.update("""
                    insert into ordinary_metadata (document_id, case_no, court_name, court_level, trial_level,
                                                   judgment_date, case_nature, cause_of_action, result_type)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, documentId, m.caseNo(), m.courtName(), m.courtLevel(), m.trialLevel(),
                    m.judgmentDate() == null || m.judgmentDate().isBlank() ? null : Date.valueOf(m.judgmentDate()),
                    m.caseNature(), m.causeOfAction(), m.resultType());
            case "GUIDING" -> jdbc.update("""
                    insert into guiding_metadata (document_id, case_name, publication_date, case_type,
                                                  related_articles, key_points)
                    values (?, ?, ?, ?, ?, ?)
                    """, documentId, m.caseName(),
                    m.publicationDate() == null || m.publicationDate().isBlank()
                            ? null : Date.valueOf(m.publicationDate()),
                    m.caseType(), m.relatedArticles(), m.keyPoints());
            case "REFERENCE" -> jdbc.update("""
                    insert into reference_metadata (document_id, case_name, repository_no, case_type,
                                                    related_articles, holding_summary)
                    values (?, ?, ?, ?, ?, ?)
                    """, documentId, m.caseName(), m.repositoryNo(), m.caseType(),
                    m.relatedArticles(), m.holdingSummary());
            default -> throw new IllegalArgumentException("未知文书类型: " + type);
        }
    }

    public CaseMetadata metadata(UUID documentId, String type) {
        return switch (type) {
            case "ORDINARY" -> jdbc.query("select * from ordinary_metadata where document_id = ?",
                    (rs, i) -> new CaseMetadata(rs.getString("case_no"), rs.getString("court_name"),
                            rs.getString("court_level"), rs.getString("trial_level"),
                            rs.getDate("judgment_date") == null ? null : rs.getDate("judgment_date").toString(),
                            rs.getString("case_nature"), rs.getString("cause_of_action"),
                            rs.getString("result_type"),
                            null, null, null, null, null, null, null), documentId)
                    .stream().findFirst().orElse(CaseMetadata.empty());
            case "GUIDING" -> jdbc.query("select * from guiding_metadata where document_id = ?",
                    (rs, i) -> new CaseMetadata(null, null, null, null, null, null, null, null,
                            rs.getString("case_name"),
                            rs.getDate("publication_date") == null ? null : rs.getDate("publication_date").toString(),
                            rs.getString("case_type"), rs.getString("related_articles"),
                            rs.getString("key_points"), null, null), documentId)
                    .stream().findFirst().orElse(CaseMetadata.empty());
            case "REFERENCE" -> jdbc.query("select * from reference_metadata where document_id = ?",
                    (rs, i) -> new CaseMetadata(null, null, null, null, null, null, null, null,
                            rs.getString("case_name"), null, rs.getString("case_type"),
                            rs.getString("related_articles"), null, rs.getString("repository_no"),
                            rs.getString("holding_summary")), documentId)
                    .stream().findFirst().orElse(CaseMetadata.empty());
            default -> CaseMetadata.empty();
        };
    }

    public void insertRevision(DocumentRevision r) {
        jdbc.update("""
                insert into document_revision (id, document_id, source_file_id, revision_no, frozen_text,
                                               text_hash, parse_note)
                values (?, ?, ?, ?, ?, ?, ?)
                """, r.id(), r.documentId(), r.sourceFileId(), r.revisionNo(), r.frozenText(),
                r.textHash(), r.parseNote());
    }

    public void insertScope(ReasonScope s) {
        jdbc.update("""
                insert into reason_scope (id, document_revision_id, start_cp, end_cp, confirmed_by, scope_hash)
                values (?, ?, ?, ?, ?, ?)
                """, s.id(), s.documentRevisionId(), s.startCp(), s.endCp(), s.confirmedBy(), s.scopeHash());
    }

    public Optional<CaseDocument> findDocument(UUID id) {
        return jdbc.query("select * from case_document where id = ?", DOC_MAPPER, id).stream().findFirst();
    }

    public Optional<DocumentRevision> findRevision(UUID id) {
        return jdbc.query("select * from document_revision where id = ?", REV_MAPPER, id).stream().findFirst();
    }

    public Optional<DocumentRevision> latestRevision(UUID documentId) {
        return jdbc.query("select * from document_revision where document_id = ? "
                + "order by revision_no desc limit 1", REV_MAPPER, documentId).stream().findFirst();
    }

    public Optional<ReasonScope> findScope(UUID id) {
        return jdbc.query("select * from reason_scope where id = ?", SCOPE_MAPPER, id).stream().findFirst();
    }

    public Optional<ScopeContext> scopeContext(UUID scopeId) {
        return findScope(scopeId).flatMap(scope -> findRevision(scope.documentRevisionId())
                .flatMap(revision -> findDocument(revision.documentId())
                        .map(document -> new ScopeContext(document, revision, scope))));
    }

    public List<CaseDocument> documentsCreatedBy(UUID userId) {
        return jdbc.query("select * from case_document where created_by = ? order by created_at desc",
                DOC_MAPPER, userId);
    }
}
