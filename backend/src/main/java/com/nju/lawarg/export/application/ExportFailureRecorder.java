package com.nju.lawarg.export.application;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.export.infrastructure.ExportRepository;
import com.nju.lawarg.identity.application.CurrentUserHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * 在独立事务中记录导出失败。导出记录只登记本系统支持的格式与真实存在的快照，
 * 未知格式或不存在的快照直接拒绝，不写入伪造的导出记录。
 */
@Service
public class ExportFailureRecorder {

    private final ExportRepository exports;
    private final JdbcTemplate jdbc;

    public ExportFailureRecorder(ExportRepository exports, JdbcTemplate jdbc) {
        this.exports = exports;
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(UUID taskId, UUID snapshotId, String format, ApiException error) {
        if (error.status().value() == 401 || error.status().value() == 403 || error.status().value() == 404) {
            return;
        }
        String fmt = format == null ? "" : format.toUpperCase();
        if (!"JSON".equals(fmt) && !"SVG".equals(fmt)) {
            return;
        }
        Integer exists = jdbc.queryForObject("select count(*) from annotation_snapshot "
                + "where id = ? and task_id = ?", Integer.class, snapshotId, taskId);
        if (exists == null || exists == 0) {
            return;
        }
        CurrentUserHolder.get().ifPresent(user -> exports.insert(UUID.randomUUID(), taskId, snapshotId,
                fmt, user.userId(), "FAILED", null, null, error.code(), false));
    }
}
