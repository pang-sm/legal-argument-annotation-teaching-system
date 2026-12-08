package com.nju.lawarg.argument;

import com.nju.lawarg.argument.graph.GraphView;
import com.nju.lawarg.argument.graph.SvgRenderer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SvgRendererTest {

    private final SvgRenderer renderer = new SvgRenderer();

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
