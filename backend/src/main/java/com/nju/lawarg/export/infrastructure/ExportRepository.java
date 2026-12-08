package com.nju.lawarg.export.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ExportRepository {

    public record ExportRow(UUID id, UUID taskId, UUID snapshotId, String format, UUID requestedBy,
                            String state, UUID fileId, String contentHash, String errorCode) {
    }

    private final JdbcTemplate jdbc;

    public ExportRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID id, UUID taskId, UUID snapshotId, String format, UUID requestedBy,
                       String state, UUID fileId, String contentHash, String errorCode) {
        jdbc.update("""
                insert into export_record (id, task_id, snapshot_id, format, requested_by, state,
                                           file_id, content_hash, error_code)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, taskId, snapshotId, format, requestedBy, state, fileId, contentHash, errorCode);
    }

    public Optional<ExportRow> find(UUID id) {
        return jdbc.query("select * from export_record where id = ?",
                (rs, i) -> new ExportRow(
                        rs.getObject("id", UUID.class), rs.getObject("task_id", UUID.class),
                        rs.getObject("snapshot_id", UUID.class), rs.getString("format"),
                        rs.getObject("requested_by", UUID.class), rs.getString("state"),
                        rs.getObject("file_id", UUID.class), rs.getString("content_hash"),
                        rs.getString("error_code")),
                id).stream().findFirst();
    }

    public Optional<ExportRow> findByFileId(UUID fileId) {
        return jdbc.query("select * from export_record where file_id = ?",
                (rs, i) -> new ExportRow(
                        rs.getObject("id", UUID.class), rs.getObject("task_id", UUID.class),
                        rs.getObject("snapshot_id", UUID.class), rs.getString("format"),
                        rs.getObject("requested_by", UUID.class), rs.getString("state"),
                        rs.getObject("file_id", UUID.class), rs.getString("content_hash"),
                        rs.getString("error_code")),
                fileId).stream().findFirst();
    }

    public List<ExportRow> listForTask(UUID taskId) {
        return jdbc.query("select * from export_record where task_id = ? order by created_at desc",
                (rs, i) -> new ExportRow(
                        rs.getObject("id", UUID.class), rs.getObject("task_id", UUID.class),
                        rs.getObject("snapshot_id", UUID.class), rs.getString("format"),
                        rs.getObject("requested_by", UUID.class), rs.getString("state"),
                        rs.getObject("file_id", UUID.class), rs.getString("content_hash"),
                        rs.getString("error_code")),
                taskId);
    }
}
