package com.nju.lawarg.common.port;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 已提交快照的只读投影。裁定、对照与导出通过该端口读取真实提交，
 * 不返回草稿，也不允许跨任务读取。
 */
public interface SnapshotReadPort {

    record ElementItem(String segmentId, String labelCode, String propositionText) {
    }

    record ArgumentItem(int index, String segmentOrRelationId, boolean relationRef) {
    }

    record RelationItem(String nodeId, String kind, List<ArgumentItem> args) {
    }

    record ArchiveEntry(String snapshotId, String ownerId, String ownerName, String sourceKind,
                        String submittedAt, String contentHash, boolean valid) {}

    /** elements 按冻结切割的片段序号排列。 */
    record SnapshotView(
            UUID snapshotId,
            UUID taskId,
            UUID ownerId,
            String sourceKind,
            UUID segVersionId,
            UUID guideVersionId,
            String contentHash,
            Instant submittedAt,
            List<ElementItem> elements,
            List<RelationItem> relationNodes,
            List<String> roots,
            boolean valid) {
    }

    SnapshotView load(UUID taskId, UUID snapshotId);

    List<SnapshotView> personalSnapshots(UUID taskId, UUID segVersionId);
}
