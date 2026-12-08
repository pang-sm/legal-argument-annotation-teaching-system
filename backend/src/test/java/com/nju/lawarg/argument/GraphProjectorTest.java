package com.nju.lawarg.argument;

import com.nju.lawarg.argument.application.RelationValidator;
import com.nju.lawarg.argument.domain.ArgumentPayload;
import com.nju.lawarg.argument.domain.NormalizedRelations;
import com.nju.lawarg.argument.graph.GraphProjector;
import com.nju.lawarg.argument.graph.GraphView;
import com.nju.lawarg.guide.domain.GuideEntry;
import com.nju.lawarg.guide.domain.GuideRuleSet;
import com.nju.lawarg.guide.domain.GuideVersion;
import com.nju.lawarg.guide.domain.LabelDefinition;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class GraphProjectorTest {

    private static final String P1 = UUID.randomUUID().toString();
    private static final String P2 = UUID.randomUUID().toString();
    private static final String P3 = UUID.randomUUID().toString();
    private static final String P4 = UUID.randomUUID().toString();
    private static final String P5 = UUID.randomUUID().toString();

    private final RelationValidator validator = new RelationValidator(500, 60);
    private final GraphProjector projector = new GraphProjector();
    private final GuideRuleSet guide = guide();
    private final Map<String, String> labels = Map.of(P1, "SF", P2, "SM", P3, "GM-L", P4, "GM-L", P5, "SM");

    private static GuideRuleSet guide() {
        UUID versionId = UUID.randomUUID();
        GuideVersion version = new GuideVersion(versionId, "v1.2", null, "h", "ACTIVE", null,
                Instant.now(), Instant.now());
        List<GuideEntry> entries = List.of(new GuideEntry(UUID.randomUUID(), versionId, "relations",
                "关系", "body", null, 0));
        List<LabelDefinition> defs = List.of(
                new LabelDefinition(UUID.randomUUID(), versionId, "SF", "SF", true, "relations", "d"),
                new LabelDefinition(UUID.randomUUID(), versionId, "SM", "SM", true, "relations", "d"),
                new LabelDefinition(UUID.randomUUID(), versionId, "GM-L", "GM", true, "relations", "d"));
        return new GuideRuleSet(version, entries, defs);
    }

    private static ArgumentPayload.ArgInput seg(String id) {
        return new ArgumentPayload.ArgInput(id, null);
    }

    private static ArgumentPayload.ArgInput rel(String id) {
        return new ArgumentPayload.ArgInput(null, id);
    }

    private GraphView project(List<ArgumentPayload.RelationNodeInput> nodes, String root) {
        var payload = new ArgumentPayload("1.0", List.of(), nodes, List.of(root));
        var result = validator.validate(payload, guide, labels, true, true);
        assertThat(result.ok()).as(result.errors().toString()).isTrue();
        Map<String, Integer> ordinals = new HashMap<>();
        ordinals.put(P1, 1);
        ordinals.put(P2, 2);
        ordinals.put(P3, 3);
        ordinals.put(P4, 4);
        ordinals.put(P5, 5);
        NormalizedRelations normalized = result.normalized();
        return projector.project(normalized, id -> "P" + ordinals.getOrDefault(id, 0), ordinals::get);
    }

    private static GraphView.VisualEdge edge(GraphView graph, String from, String to) {
        return graph.edges().stream()
                .filter(e -> e.from().equals(from) && e.to().equals(to))
                .findFirst().orElseThrow(() -> new AssertionError("缺少连线 " + from + " → " + to));
    }

    @Test
    void supportProducesSolidNodeWithArrowToSupportedProposition() {
        String s = UUID.randomUUID().toString();
        GraphView graph = project(List.of(
                new ArgumentPayload.RelationNodeInput(s, "S", List.of(seg(P1), seg(P2)))), s);
        assertThat(graph.nodes()).extracting(GraphView.VisualNode::kind)
                .containsExactlyInAnyOrder("PROP", "PROP", "REL");
        GraphView.VisualNode relNode = graph.nodes().stream()
                .filter(n -> n.id().equals(s)).findFirst().orElseThrow();
        assertThat(relNode.relation()).isEqualTo("S");
        assertThat(edge(graph, P1, s).arrow()).isFalse();
        assertThat(edge(graph, s, P2).arrow()).isTrue();
        assertThat(edge(graph, s, P2).lateral()).isFalse();
    }

    @Test
    void attackOnSupportPointsToSupportNode() {
        String s = UUID.randomUUID().toString();
        String a = UUID.randomUUID().toString();
        GraphView graph = project(List.of(
                new ArgumentPayload.RelationNodeInput(s, "S", List.of(seg(P1), seg(P2))),
                new ArgumentPayload.RelationNodeInput(a, "A", List.of(seg(P3), rel(s)))), a);
        assertThat(edge(graph, a, s).arrow()).isTrue();
        assertThat(graph.nodes().stream().filter(n -> n.id().equals(a)).findFirst().orElseThrow().relation())
                .isEqualTo("A");
        assertThat(graph.nodes().stream().filter(n -> "REL".equals(n.kind())).count()).isEqualTo(2);
    }

    @Test
    void matchOverJointMergesIntoOnePlusNode() {
        String j = UUID.randomUUID().toString();
        String m = UUID.randomUUID().toString();
        GraphView graph = project(List.of(
                new ArgumentPayload.RelationNodeInput(j, "J", List.of(seg(P1), seg(P2))),
                new ArgumentPayload.RelationNodeInput(m, "M", List.of(rel(j), seg(P3)))), m);
        // §6.3.1：组合与匹配合并为一个“+”节点，不产生独立 M 节点
        assertThat(graph.nodes()).extracting(GraphView.VisualNode::id).doesNotContain(m);
        assertThat(graph.nodes().stream().filter(n -> "REL".equals(n.kind())).count()).isEqualTo(1);
        assertThat(edge(graph, j, P3).arrow()).isTrue();
        assertThat(edge(graph, j, P3).lateral()).isTrue();
        assertThat(edge(graph, P1, j).arrow()).isFalse();
    }

    @Test
    void supportOverMatchStartsFromMatchedGeneralProposition() {
        String m = UUID.randomUUID().toString();
        String s = UUID.randomUUID().toString();
        GraphView graph = project(List.of(
                new ArgumentPayload.RelationNodeInput(m, "M", List.of(seg(P1), seg(P3))),
                new ArgumentPayload.RelationNodeInput(s, "S", List.of(rel(m), seg(P5)))), s);
        // §6.3.4：支持边自被匹配的一般判断节点发出
        assertThat(edge(graph, P3, s).arrow()).isFalse();
        assertThat(edge(graph, s, P5).arrow()).isTrue();
        assertThat(graph.edges().stream().anyMatch(e -> e.from().equals(m) && e.to().equals(s)))
                .isFalse();
    }

    @Test
    void jointOfTwoMatchesKeepsBothRelationNodes() {
        String m1 = UUID.randomUUID().toString();
        String m2 = UUID.randomUUID().toString();
        String j = UUID.randomUUID().toString();
        GraphView graph = project(List.of(
                new ArgumentPayload.RelationNodeInput(m1, "M", List.of(seg(P1), seg(P3))),
                new ArgumentPayload.RelationNodeInput(m2, "M", List.of(seg(P2), seg(P4))),
                new ArgumentPayload.RelationNodeInput(j, "J", List.of(rel(m1), rel(m2)))), j);
        assertThat(graph.nodes().stream().filter(n -> "REL".equals(n.kind())).count()).isEqualTo(3);
        assertThat(edge(graph, m1, j).arrow()).isFalse();
        assertThat(edge(graph, m2, j).arrow()).isFalse();
    }

    @Test
    void emptyRelationsProduceEmptyGraph() {
        GraphView graph = projector.project(NormalizedRelations.empty(), id -> "P?", id -> 0);
        assertThat(graph.nodes()).isEmpty();
    }
}
