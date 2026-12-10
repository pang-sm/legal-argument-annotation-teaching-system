package com.nju.lawarg.guide.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.nju.lawarg.common.Json;
import com.nju.lawarg.guide.domain.GuideEntry;
import com.nju.lawarg.guide.domain.GuideVersion;
import com.nju.lawarg.guide.domain.LabelDefinition;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class GuideRepository {

    private static final RowMapper<GuideVersion> VERSION_MAPPER = (rs, i) -> new GuideVersion(
            rs.getObject("id", UUID.class),
            rs.getString("version_code"),
            rs.getObject("source_file_id", UUID.class),
            rs.getString("source_hash"),
            rs.getString("state"),
            rs.getObject("confirmed_by", UUID.class),
            rs.getTimestamp("effective_at") == null ? null : rs.getTimestamp("effective_at").toInstant(),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbc;

    public GuideRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insertVersion(GuideVersion v) {
        jdbc.update("""
                insert into guide_version (id, version_code, source_file_id, source_hash, state,
                                           confirmed_by, effective_at)
                values (?, ?, ?, ?, ?, ?, ?)
                """, v.id(), v.versionCode(), v.sourceFileId(), v.sourceHash(), v.state(),
                v.confirmedBy(), v.effectiveAt() == null ? null : java.sql.Timestamp.from(v.effectiveAt()));
    }

    public void insertEntry(GuideEntry e) {
        jdbc.update("""
                insert into guide_entry (id, guide_version_id, section_key, title, body, example_ref, ordinal)
                values (?, ?, ?, ?, ?, ?, ?)
                """, e.id(), e.guideVersionId(), e.sectionKey(), e.title(), e.body(), e.exampleRef(), e.ordinal());
    }

    public void insertLabel(LabelDefinition l) {
        jdbc.update("""
                insert into label_definition (id, guide_version_id, code, base_type, is_proposition,
                                              section_key, definition)
                values (?, ?, ?, ?, ?, ?, ?)
                """, l.id(), l.guideVersionId(), l.code(), l.baseType(), l.proposition(),
                l.sectionKey(), l.definition());
    }

    public Optional<GuideVersion> findVersion(UUID id) {
        return jdbc.query("select * from guide_version where id = ?", VERSION_MAPPER, id).stream().findFirst();
    }

    public Optional<GuideVersion> findActive() {
        return jdbc.query("select * from guide_version where state = 'ACTIVE'", VERSION_MAPPER).stream().findFirst();
    }

    /** Serializes enable/seed, even when there is no active guide yet. */
    public void lockActivation() {
        jdbc.queryForObject("select singleton from guide_activation_lock where singleton for update", Boolean.class);
    }

    /** A formal task keeps its selected guide active until its binding commits. */
    public void shareActivationLock() {
        jdbc.queryForObject("select singleton from guide_activation_lock where singleton for share", Boolean.class);
    }

    public Optional<GuideVersion> findByCodeAndHash(String versionCode, String sourceHash) {
        return jdbc.query("select * from guide_version where version_code = ? and source_hash = ?",
                VERSION_MAPPER, versionCode, sourceHash).stream().findFirst();
    }

    public List<GuideVersion> listVersions() {
        return jdbc.query("select * from guide_version order by created_at desc", VERSION_MAPPER);
    }

    public List<GuideEntry> entries(UUID versionId) {
        return jdbc.query("select * from guide_entry where guide_version_id = ? order by ordinal, section_key",
                (rs, i) -> new GuideEntry(
                        rs.getObject("id", UUID.class),
                        rs.getObject("guide_version_id", UUID.class),
                        rs.getString("section_key"),
                        rs.getString("title"),
                        rs.getString("body"),
                        rs.getString("example_ref"),
                        rs.getInt("ordinal")),
                versionId);
    }

    public List<LabelDefinition> labels(UUID versionId) {
        return jdbc.query("select * from label_definition where guide_version_id = ? order by code",
                (rs, i) -> new LabelDefinition(
                        rs.getObject("id", UUID.class),
                        rs.getObject("guide_version_id", UUID.class),
                        rs.getString("code"),
                        rs.getString("base_type"),
                        rs.getBoolean("is_proposition"),
                        rs.getString("section_key"),
                        rs.getString("definition")),
                versionId);
    }

    public void activate(UUID id, UUID confirmedBy) {
        jdbc.update("update guide_version set state = 'RETIRED', updated_at = now() where state = 'ACTIVE'");
        jdbc.update("update guide_version set state = 'ACTIVE', confirmed_by = ?, effective_at = now(), "
                + "updated_at = now() where id = ?", confirmedBy, id);
    }

    public long countLabels(UUID versionId) {
        Long n = jdbc.queryForObject("select count(*) from label_definition where guide_version_id = ?",
                Long.class, versionId);
        return n == null ? 0 : n;
    }

    public long countEntries(UUID versionId) {
        Long n = jdbc.queryForObject("select count(*) from guide_entry where guide_version_id = ?",
                Long.class, versionId);
        return n == null ? 0 : n;
    }

    /** 供种子数据读取嵌套 JSON 段落。 */
    public static JsonNode parseSections(String json) {
        return Json.readTree(json);
    }
}
