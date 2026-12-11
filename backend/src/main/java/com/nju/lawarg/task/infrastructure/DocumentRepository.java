package com.nju.lawarg.task.infrastructure;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.PageRequest;
import com.nju.lawarg.common.PageView;
import com.nju.lawarg.task.application.DocumentService.RevisionSummary;
import com.nju.lawarg.task.domain.CaseDocument;
import com.nju.lawarg.task.domain.CaseMetadata;
import com.nju.lawarg.task.domain.DocumentRevision;
import com.nju.lawarg.task.domain.ReasonScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
            rs.getTimestamp("created_at").toInstant(),
            rs.getObject("revised_by", UUID.class), rs.getString("redaction_scope"), rs.getString("redaction_note"));

    private static final RowMapper<ReasonScope> SCOPE_MAPPER = (rs, i) -> new ReasonScope(
            rs.getObject("id", UUID.class),
            rs.getObject("document_revision_id", UUID.class),
            rs.getInt("start_cp"),
            rs.getInt("end_cp"),
            rs.getObject("confirmed_by", UUID.class),
            rs.getTimestamp("confirmed_at").toInstant(),
            rs.getString("scope_hash"));

    private static final String VISIBLE = """
            (:creator and d.created_by = :userId or exists (
                select 1 from document_revision dr
                join reason_scope sc on sc.document_revision_id = dr.id
                join annotation_task t on t.scope_id = sc.id
                left join task_member m on m.task_id = t.id and m.user_id = :userId and m.ended_at is null
                where dr.document_id = d.id and (
                    (:creator and (t.created_by = :userId or m.member_kind = 'MANAGER'))
                    or (:annotator and m.member_kind = 'ANNOTATOR')
                    or (:adjudicator and m.member_kind = 'ADJUDICATOR')
                )
            ))
            """;

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public DocumentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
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
                                               text_hash, parse_note, created_at, revised_by, redaction_scope, redaction_note)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, r.id(), r.documentId(), r.sourceFileId(), r.revisionNo(), r.frozenText(),
                r.textHash(), r.parseNote(), java.sql.Timestamp.from(r.createdAt()), r.revisedBy(),
                r.redactionScope(), r.redactionNote());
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

    public Optional<CaseDocument> lockOwnedDocument(UUID id, UUID userId) {
        return jdbc.query("select * from case_document where id = ? and created_by = ? for update",
                DOC_MAPPER, id, userId).stream().findFirst();
    }

    public PageView<CaseDocument> pageVisible(UUID userId, Set<String> roles, String documentType,
                                              String keyword, PageRequest page) {
        var parameters = visibility(userId, roles).addValue("documentType", documentType)
                .addValue("keyword", keyword == null ? "" : keyword.trim());
        return paged("d.*", "from case_document d where " + VISIBLE + """
                and (cast(:documentType as text) is null or d.document_type = :documentType)
                and strpos(lower(d.title), lower(:keyword)) > 0
                """, "d.created_at desc, d.id desc", parameters, page, DOC_MAPPER);
    }

    public PageView<RevisionSummary> pageRevisions(UUID id, UUID userId, Set<String> roles, PageRequest page) {
        var parameters = requireVisible(id, userId, roles);
        return paged("r.id, r.revision_no, r.text_hash, r.parse_note, r.created_at",
                "from document_revision r where r.document_id = :id", "r.revision_no desc", parameters, page,
                (rs, row) -> new RevisionSummary(rs.getObject("id", UUID.class), rs.getInt("revision_no"),
                        rs.getString("text_hash"), rs.getString("parse_note"), rs.getTimestamp("created_at").toInstant()));
    }

    public PageView<ReasonScope> pageScopes(UUID id, UUID revisionId, UUID userId, Set<String> roles, PageRequest page) {
        var parameters = requireVisible(id, userId, roles).addValue("revisionId", revisionId);
        if (revisionId != null && !Boolean.TRUE.equals(named.queryForObject("""
                select exists(select 1 from document_revision where id = :revisionId and document_id = :id)
                """, parameters, Boolean.class))) {
            throw ApiException.notFound("文书修订不存在");
        }
        return paged("sc.*", """
                from reason_scope sc join document_revision r on r.id = sc.document_revision_id
                where r.document_id = :id and (cast(:revisionId as uuid) is null or r.id = :revisionId)
                """, "sc.confirmed_at desc, sc.id desc", parameters, page, SCOPE_MAPPER);
    }

    private MapSqlParameterSource requireVisible(UUID id, UUID userId, Set<String> roles) {
        var parameters = visibility(userId, roles).addValue("id", id);
        if (!Boolean.TRUE.equals(named.queryForObject("select exists(select 1 from case_document d where d.id = :id and "
                + VISIBLE + ")", parameters, Boolean.class))) {
            throw ApiException.notFound("文书不存在");
        }
        return parameters;
    }

    private MapSqlParameterSource visibility(UUID userId, Set<String> roles) {
        return new MapSqlParameterSource().addValue("userId", userId).addValue("creator", roles.contains("CREATOR"))
                .addValue("annotator", roles.contains("ANNOTATOR")).addValue("adjudicator", roles.contains("ADJUDICATOR"));
    }

    private <T> PageView<T> paged(String columns, String filter, String order, MapSqlParameterSource parameters,
                                 PageRequest page, RowMapper<T> mapper) {
        parameters.addValue("size", page.pageSize()).addValue("offset", page.offset());
        long total = named.queryForObject("select count(*) " + filter, parameters, Long.class);
        var rows = named.query("select " + columns + " " + filter + " order by " + order + " limit :size offset :offset",
                parameters, mapper);
        return PageView.of(page, rows, total);
    }

    public List<CaseDocument> documentsCreatedBy(UUID userId) {
        return jdbc.query("select * from case_document where created_by = ? order by created_at desc",
                DOC_MAPPER, userId);
    }
}
