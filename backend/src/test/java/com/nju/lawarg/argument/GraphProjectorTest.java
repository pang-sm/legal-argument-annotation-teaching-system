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
import com.nju.lawarg.argument.domain.RelationKind;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class GraphProjectorTest {
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"M_J,1", "S_M,2", "J_M,3", "A_S,2"})
    void revisedGuideNestedExamplesPreserveGraphAndSvg(String example, int relationCount) throws Exception {
        String inner = UUID.randomUUID().toString(), outer = UUID.randomUUID().toString(), other = UUID.randomUUID().toString();
        List<ArgumentPayload.RelationNodeInput> input = switch (example) {
            case "M_J" -> List.of(new ArgumentPayload.RelationNodeInput(inner, "J", List.of(seg(P1), seg(P2))),
                    new ArgumentPayload.RelationNodeInput(outer, "M", List.of(rel(inner), seg(P3))));
            case "S_M" -> List.of(new ArgumentPayload.RelationNodeInput(inner, "M", List.of(seg(P1), seg(P3))),
                    new ArgumentPayload.RelationNodeInput(outer, "S", List.of(rel(inner), seg(P5))));
            case "J_M" -> List.of(new ArgumentPayload.RelationNodeInput(inner, "M", List.of(seg(P1), seg(P3))),
                    new ArgumentPayload.RelationNodeInput(other, "M", List.of(seg(P2), seg(P4))),
                    new ArgumentPayload.RelationNodeInput(outer, "J", List.of(rel(inner), rel(other))));
            case "A_S" -> List.of(new ArgumentPayload.RelationNodeInput(inner, "S", List.of(seg(P1), seg(P2))),
                    new ArgumentPayload.RelationNodeInput(outer, "A", List.of(seg(P5), rel(inner))));
            default -> throw new AssertionError(example);
        };
        var graph = project(input, outer);
        assertThat(graph.nodes().stream().filter(n -> n.kind().equals("REL"))).hasSize(relationCount);
        String svg = new com.nju.lawarg.argument.graph.SvgRenderer().render(graph, Map.of("example", example));
        var xml = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new java.io.ByteArrayInputStream(svg.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(xml.getElementsByTagName("line").getLength()).isEqualTo(graph.edges().size());
        for (var node : graph.nodes()) { assertThat(svg).contains("data-node=\"" + node.id() + "\""); }
        for (var edge : graph.edges()) {
            assertThat(graph.nodes()).extracting(GraphView.VisualNode::id).contains(edge.from(), edge.to());
        }
    }

    private static final String P1 = UUID.randomUUID().toString();
    private static final String P2 = UUID.randomUUID().toString();
    private static final String P3 = UUID.randomUUID().toString();
    private static final String P4 = UUID.randomUUID().toString();
    private static final String P5 = UUID.randomUUID().toString();

    private final RelationValidator validator = new RelationValidator(500, 60);
    private final GraphProjector projector = new GraphProjector();
    private final GuideRuleSet guide = guide();
    private final Map<String, String> labels = Map.of(P1, "SF", P2, "SM", P3, "GM-L", P4, "GM-L", P5, "SM");

    @Test
    void identityRepresentativesAndSupportRolesShareTheSamePropositions() {
        var identity = new NormalizedRelations.NormalizedNode("i", RelationKind.I,
                List.of(new NormalizedRelations.SegmentArg("P1"), new NormalizedRelations.SegmentArg("P2")), "");
        var first = new NormalizedRelations.NormalizedNode("s1", RelationKind.S,
                List.of(new NormalizedRelations.SegmentArg("P1"), new NormalizedRelations.SegmentArg("P3")), "");
        var second = new NormalizedRelations.NormalizedNode("s2", RelationKind.S,
                List.of(new NormalizedRelations.SegmentArg("P3"), new NormalizedRelations.SegmentArg("P4")), "");
        var relations = new NormalizedRelations(List.of(identity, first, second), List.of("i", "s1", "s2"), Map.of());
        java.util.function.Function<String, Integer> ordinal = id -> Integer.parseInt(id.substring(1));

        assertThat(new com.nju.lawarg.argument.application.ExpressionFormatter()
                .formatRoots(relations, id -> id, ordinal)).containsExactly("I(P1, P2)", "S(P2, P3)", "S(P3, P4)");
        assertThat(com.nju.lawarg.argument.application.PropositionRoles.derive(relations, ordinal))
                .containsExactlyInAnyOrderEntriesOf(Map.of("P2", "PREMISE", "P3", "INTERMEDIATE_CONCLUSION",
                        "P4", "CONCLUSION"));
        var third = new NormalizedRelations.NormalizedNode("s3", RelationKind.S,
                List.of(new NormalizedRelations.SegmentArg("P4"), new NormalizedRelations.NodeArg("i")), "");
        var byReference = new NormalizedRelations(List.of(identity, third), List.of("i", "s3"), Map.of());
        assertThat(new com.nju.lawarg.argument.application.ExpressionFormatter()
                .formatRoots(byReference, id -> id, ordinal)).containsExactly("I(P1, P2)", "S(P4, P2)");
        assertThat(com.nju.lawarg.argument.application.PropositionRoles.derive(byReference, ordinal))
                .containsExactlyInAnyOrderEntriesOf(Map.of("P4", "PREMISE", "P2", "CONCLUSION"));
    }

    @Test
    void identityDisplaysMembersInOneRectangleAndUsesLargestOrdinalAsRepresentative() {
        String identity = UUID.randomUUID().toString(), support = UUID.randomUUID().toString();
        GraphView graph = project(List.of(
                new ArgumentPayload.RelationNodeInput(identity, "I", List.of(seg(P1), seg(P2))),
                new ArgumentPayload.RelationNodeInput(support, "S", List.of(seg(P2), seg(P5)))), support);
        var group = graph.nodes().stream().filter(n -> n.segmentIds().contains(P1)).findFirst().orElseThrow();
        assertThat(group.kind()).isEqualTo("PROP");
        assertThat(group.label()).isEqualTo("P1/P2");
        assertThat(group.id()).isEqualTo(P2);
        assertThat(group.segmentIds()).containsExactly(P1, P2);
        assertThat(graph.nodes()).extracting(GraphView.VisualNode::id).doesNotContain(identity, P1);
        assertThat(edge(graph, P2, support).arrow()).isFalse();
    }

    @Test
    void collectionOfMergedMatchesHasNoEdgesToMissingVisualNodes() {
        String j1 = UUID.randomUUID().toString(), m1 = UUID.randomUUID().toString();
        String m2 = UUID.randomUUID().toString(), outer = UUID.randomUUID().toString();
        var graph = project(List.of(
                new ArgumentPayload.RelationNodeInput(j1, "J", List.of(seg(P1), seg(P2))),
                new ArgumentPayload.RelationNodeInput(m1, "M", List.of(rel(j1), seg(P3))),
                new ArgumentPayload.RelationNodeInput(m2, "M", List.of(seg(P5), seg(P4))),
                new ArgumentPayload.RelationNodeInput(outer, "J", List.of(rel(m1), rel(m2)))), outer);
        assertThat(edge(graph, j1, outer).arrow()).isFalse();
        var ids = graph.nodes().stream().map(GraphView.VisualNode::id).toList();
        assertThat(graph.edges()).allSatisfy(e -> {
            assertThat(ids).contains(e.from());
            assertThat(ids).contains(e.to());
        });
    }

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
    void anUnusualSupportRemainsAStructureToReviewWithoutALegalFinding() throws Exception {
        var id = UUID.randomUUID().toString();
        var support = new ArgumentPayload.RelationNodeInput(id, "S", List.of(seg(P2), seg(P3)));
        var result = validator.validate(new ArgumentPayload("1.0", List.of(), List.of(support), List.of(id)),
                guide, labels, true, true);
        assertThat(result.ok()).isTrue();
        assertThat(result.errors()).isEmpty();
        assertThat(result.warnings()).singleElement().satisfies(warning -> {
            assertThat(warning.code()).isEqualTo("UNUSUAL_SUPPORT_DIRECTION");
            assertThat(warning.objectId()).isEqualTo(id);
            assertThat(warning.guideSection()).isEqualTo("§5.1.1");
            assertThat(warning.message()).isEqualTo("个别规范判断支持一般规范/事实判断在理论上少见，请复核");
        });

        var graph = projector.project(result.normalized(),
                segment -> segment.equals(P2) ? "P2" : "P3", segment -> segment.equals(P2) ? 2 : 3);
        assertThat(edge(graph, P2, id).arrow()).isFalse();
        assertThat(edge(graph, id, P3).arrow()).isTrue();
        var svg = new com.nju.lawarg.argument.graph.SvgRenderer().render(graph, Map.of());
        var xml = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new java.io.ByteArrayInputStream(svg.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(xml.getDocumentElement().getAttribute("aria-label")).isEqualTo("法律论证结构图");
        var text = xml.getElementsByTagName("text");
        assertThat(text.getLength()).isEqualTo(2);
        assertThat(List.of(text.item(0).getTextContent(), text.item(1).getTextContent()))
                .containsExactlyInAnyOrder("P2", "P3");
    }

    @Test
    void emptyRelationsProduceEmptyGraph() {
        GraphView graph = projector.project(NormalizedRelations.empty(), id -> "P?", id -> 0);
        assertThat(graph.nodes()).isEmpty();
    }
}
