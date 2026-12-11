package com.nju.lawarg.argument;

import com.nju.lawarg.argument.application.DifferenceEngine;
import com.nju.lawarg.common.port.SnapshotReadPort;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DifferenceEngineTest {

    private final DifferenceEngine engine = new DifferenceEngine();

    @Test
    void differentSegmentationsCompareOnlyBoundaries() {
        var a = snapshot(List.of(P1, P2), List.of(new SnapshotReadPort.ElementItem(P1, "SF", null)));
        var original = snapshot(List.of(P2, P1), List.of(new SnapshotReadPort.ElementItem(P2, "SM", null)));
        var b = new SnapshotReadPort.SnapshotView(original.snapshotId(), original.taskId(), original.ownerId(),
                original.sourceKind(), UUID.randomUUID(), original.guideVersionId(), original.contentHash(),
                original.submittedAt(), original.elements(), original.relationNodes(), original.roots(), true);
        var report = engine.compare(a, b, List.of(10, 20), List.of(15, 20));
        assertThat(report.boundaryDiffs()).hasSize(2);
        assertThat(report.elementDiffs()).isEmpty();
        assertThat(report.relationDiffs()).isEmpty();
    }

    @Test
    void exactMatchCannotBeReusedForAnotherRelation() {
        var one = snapshot(List.of(P1, P2), List.of());
        var another = new SnapshotReadPort.RelationItem(UUID.randomUUID().toString(), "S", List.of(
                new SnapshotReadPort.ArgumentItem(0, P2, false),
                new SnapshotReadPort.ArgumentItem(1, P1, false)));
        var a = new SnapshotReadPort.SnapshotView(one.snapshotId(), one.taskId(), one.ownerId(),
                one.sourceKind(), one.segVersionId(), one.guideVersionId(), one.contentHash(), one.submittedAt(),
                List.of(), List.of(one.relationNodes().get(0), another), List.of(S, another.nodeId()), true);
        assertThat(engine.compare(a, one).relationDiffs()).extracting(DifferenceEngine.RelationDiff::kind)
                .containsExactly("ONLY_A");
    }
    private static final String P1 = UUID.randomUUID().toString();
    private static final String P2 = UUID.randomUUID().toString();
    private static final String S = UUID.randomUUID().toString();
    private static final UUID SEG = UUID.randomUUID();

    private static SnapshotReadPort.SnapshotView snapshot(List<String> argOrder,
                                                          List<SnapshotReadPort.ElementItem> elements) {
        return new SnapshotReadPort.SnapshotView(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "PERSONAL", SEG, UUID.randomUUID(), "hash", Instant.now(),
                elements,
                List.of(new SnapshotReadPort.RelationItem(S, "S", List.of(
                        new SnapshotReadPort.ArgumentItem(0, argOrder.get(0), false),
                        new SnapshotReadPort.ArgumentItem(1, argOrder.get(1), false)))),
                List.of(S), true);
    }

    @Test
    void reversedOrderedPairIsReportedAsDirectionDifference() {
        var a = snapshot(List.of(P1, P2), List.of(
                new SnapshotReadPort.ElementItem(P1, "SF", null),
                new SnapshotReadPort.ElementItem(P2, "SM", null)));
        var b = snapshot(List.of(P2, P1), List.of(
                new SnapshotReadPort.ElementItem(P1, "SF", null),
                new SnapshotReadPort.ElementItem(P2, "SM", null)));
        var report = engine.compare(a, b);
        assertThat(report.relationDiffs()).extracting(DifferenceEngine.RelationDiff::kind)
                .containsExactly("DIRECTION");
        assertThat(report.elementDiffs()).isEmpty();
    }

    @Test
    void elementLabelDifferenceIsReported() {
        var a = snapshot(List.of(P1, P2), List.of(
                new SnapshotReadPort.ElementItem(P1, "SF", null),
                new SnapshotReadPort.ElementItem(P2, "SM", null)));
        var b = snapshot(List.of(P1, P2), List.of(
                new SnapshotReadPort.ElementItem(P1, "SF", null),
                new SnapshotReadPort.ElementItem(P2, "GM-L", null)));
        var report = engine.compare(a, b);
        assertThat(report.elementDiffs()).hasSize(1);
        assertThat(report.elementDiffs().get(0).kind()).isEqualTo("DIFFERENT");
        assertThat(report.elementDiffs().get(0).labelA()).isEqualTo("SM");
        assertThat(report.elementDiffs().get(0).labelB()).isEqualTo("GM-L");
        assertThat(report.relationDiffs()).isEmpty();
    }

    @Test
    void identicalStructuresHaveNoDifferences() {
        var a = snapshot(List.of(P1, P2), List.of(
                new SnapshotReadPort.ElementItem(P1, "SF", null),
                new SnapshotReadPort.ElementItem(P2, "SM", null)));
        var b = snapshot(List.of(P1, P2), List.of(
                new SnapshotReadPort.ElementItem(P1, "SF", null),
                new SnapshotReadPort.ElementItem(P2, "SM", null)));
        var report = engine.compare(a, b);
        assertThat(report.totalDifferences()).isZero();
        assertThat(report.sameSegmentation()).isTrue();
    }

    @Test
    void comparesNestedReferencesThroughTheLargestOrdinalIdentityMember() {
        String p3 = UUID.randomUUID().toString();
        String p4 = UUID.randomUUID().toString();
        var elements = List.of(new SnapshotReadPort.ElementItem(P1, "SF", null),
                new SnapshotReadPort.ElementItem(P2, "SF", null),
                new SnapshotReadPort.ElementItem(p3, "SF", null),
                new SnapshotReadPort.ElementItem(p4, "SF", null));
        var i1 = node("i1", "I", new SnapshotReadPort.ArgumentItem(0, P1, false),
                new SnapshotReadPort.ArgumentItem(1, P2, false));
        var i2 = node("i2", "I", new SnapshotReadPort.ArgumentItem(0, p3, false),
                new SnapshotReadPort.ArgumentItem(1, P2, false));
        var a = identitySnapshot(elements, i1, i2, p4, "i1", true);
        var b = identitySnapshot(elements, i1, i2, p4, p3, false);

        assertThat(engine.compare(a, b).relationDiffs()).isEmpty();
        assertThat(a.relationNodes().get(2).args().getFirst().segmentOrRelationId()).isEqualTo("i1");
    }

    private static SnapshotReadPort.SnapshotView identitySnapshot(List<SnapshotReadPort.ElementItem> elements,
            SnapshotReadPort.RelationItem i1, SnapshotReadPort.RelationItem i2, String target,
            String source, boolean relationRef) {
        return new SnapshotReadPort.SnapshotView(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "PERSONAL", SEG, UUID.randomUUID(), "hash", Instant.now(), elements,
                List.of(i1, i2, node("s", "S", new SnapshotReadPort.ArgumentItem(0, source, relationRef),
                        new SnapshotReadPort.ArgumentItem(1, target, false)),
                        node("a", "A", new SnapshotReadPort.ArgumentItem(0, target, false),
                                new SnapshotReadPort.ArgumentItem(1, "s", true))),
                List.of("i1", "i2", "s", "a"), true);
    }

    private static SnapshotReadPort.RelationItem node(String id, String kind, SnapshotReadPort.ArgumentItem... args) {
        return new SnapshotReadPort.RelationItem(id, kind, List.of(args));
    }

    @Test
    void boundaryComparisonOnlyLocatesPositions() {
        var diffs = engine.compareBoundaries(List.of(10, 20), List.of(10, 25));
        assertThat(diffs).extracting(DifferenceEngine.BoundaryDiff::kind)
                .containsExactlyInAnyOrder("ONLY_A", "ONLY_B");
    }
}
