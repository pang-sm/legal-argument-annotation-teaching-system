package com.nju.lawarg.annotation.application;

import com.nju.lawarg.annotation.infrastructure.SnapshotRepository;
import com.nju.lawarg.common.port.SnapshotReadPort;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** DEMO sources accepted by teaching. A new activity takes a shared publication lock. */
@Service
public class PublishedDemoReader {

    public record Segment(UUID id, int ordinal, int startCp, int endCp, String quote) {}

    public record Source(UUID taskId, UUID scopeId, UUID guideVersionId, UUID snapshotId, UUID segVersionId,
                         List<Segment> segments) {}

    private final SnapshotRepository snapshots;

    public PublishedDemoReader(SnapshotRepository snapshots) {
        this.snapshots = snapshots;
    }

    public Optional<Source> lockCurrent(UUID snapshotId) {
        return snapshots.lockPublishedDemo(snapshotId);
    }

    public Optional<SnapshotReadPort.SnapshotView> historical(UUID taskId, UUID snapshotId) {
        return snapshots.hasDemoPublication(taskId, snapshotId)
                ? Optional.of(snapshots.load(taskId, snapshotId)) : Optional.empty();
    }
}
