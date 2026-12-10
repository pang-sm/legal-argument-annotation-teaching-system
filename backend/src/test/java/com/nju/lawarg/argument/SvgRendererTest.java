package com.nju.lawarg.argument;

import com.nju.lawarg.argument.graph.GraphView;
import com.nju.lawarg.argument.graph.SvgRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SvgRendererTest {

    private final SvgRenderer renderer = new SvgRenderer();

    @ParameterizedTest
    @CsvSource({"200,100,139.00,100.00,186.00,100.00",
            "0,100,61.00,100.00,14.00,100.00",
            "100,0,100.00,79.00,100.00,14.00",
            "200,200,121.00,121.00,190.10,190.10"})
    void edgesMeetNodeBoundariesInEveryDirection(double targetX, double targetY,
                                                String x1, String y1, String x2, String y2) {
        var graph = new GraphView(320, 320, true, List.of(
                new GraphView.VisualNode("p", "PROP", null, "P1", 100, 100, 78, 42, List.of(), List.of("p")),
                new GraphView.VisualNode("r", "REL", "S", null, targetX, targetY, 32, 32, List.of(), List.of())),
                List.of(new GraphView.VisualEdge("p", "r", true, false, List.of())));
        assertThat(renderer.render(graph, Map.of())).contains("<line x1=\"" + x1 + "\" y1=\"" + y1
                + "\" x2=\"" + x2 + "\" y2=\"" + y2 + "\"");
    }

    private static GraphView graphWithLabel(String label) {
        return new GraphView(320, 200, true,
                List.of(new GraphView.VisualNode("p1", "PROP", null, label, 100, 100, 78, 42,
                                List.of("r1"), List.of("p1")),
                        new GraphView.VisualNode("r1", "REL", "S", null, 180, 140, 32, 32,
                                List.of("r1"), List.of())),
                List.of(new GraphView.VisualEdge("p1", "r1", false, false, List.of("r1"))));
    }

    @Test
    void escapesUserControlledLabels() {
        String svg = renderer.render(graphWithLabel("<script>alert(1)</script>"),
                Map.of("snapshotId", "s1"));
        assertThat(svg).doesNotContain("<script>");
        assertThat(svg).contains("&lt;script&gt;");
    }

    @Test
    void rendersNodeSymbolsPerGuide() {
        GraphView graph = new GraphView(320, 240, true,
                List.of(new GraphView.VisualNode("a", "REL", "S", null, 60, 60, 32, 32, List.of(), List.of()),
                        new GraphView.VisualNode("b", "REL", "A", null, 120, 60, 32, 32, List.of(), List.of()),
                        new GraphView.VisualNode("c", "REL", "J", null, 180, 60, 32, 32, List.of(), List.of()),
                        new GraphView.VisualNode("d", "REL", "I", null, 240, 60, 34, 26, List.of(), List.of())),
                List.of());
        String svg = renderer.render(graph, Map.of());
        assertThat(svg).contains("fill=\"#3a4160\"");  // 支持实心
        assertThat(svg).contains("fill=\"#ffffff\"");  // 反对空心
        assertThat(svg).contains(">+</text>");          // 组合/匹配
        assertThat(svg).contains(">/</text>");          // 同一
        assertThat(svg).contains("layout-1");
    }

    @Test
    void doesNotEmbedScriptsOrRemoteResources() {
        String svg = renderer.render(graphWithLabel("P1"), Map.of("snapshotId", "s1"));
        assertThat(svg).doesNotContain("href=\"http").doesNotContain("<script")
                .doesNotContain("onload").doesNotContain("<image");
    }
}
