package com.nju.lawarg.argument.graph;

import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 输出独立、可复现的 SVG。图形中不嵌入文书全文、脚本或远程资源；
 * 文本按 XML 规则转义，属性不含用户可执行内容。
 */
@Service
public class SvgRenderer {

    public static final String LAYOUT_VERSION = "layout-1";

    public String render(GraphView graph, Map<String, String> metadata) {
        if (graph == null || graph.nodes().isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(4096);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ")
                .append(graph.width()).append(' ').append(graph.height())
                .append("\" width=\"").append(graph.width()).append("\" height=\"")
                .append(graph.height()).append("\" role=\"img\" aria-label=\"法律论证结构图\">\n");
        sb.append("  <metadata>");
        for (Map.Entry<String, String> e : metadata.entrySet()) {
            sb.append("<entry key=\"").append(escapeAttr(e.getKey())).append("\">")
                    .append(escape(e.getValue())).append("</entry>");
        }
        sb.append("<entry key=\"layoutVersion\">").append(LAYOUT_VERSION).append("</entry>");
        sb.append("</metadata>\n");
        sb.append("  <defs>\n");
        sb.append("    <marker id=\"arrow\" viewBox=\"0 0 10 10\" refX=\"9\" refY=\"5\" markerWidth=\"7\" ")
                .append("markerHeight=\"7\" orient=\"auto-start-reverse\"><path d=\"M0,0 L10,5 L0,10 z\" ")
                .append("fill=\"#3a4160\"/></marker>\n");
        sb.append("  </defs>\n");
        sb.append("  <g stroke-linecap=\"round\">\n");

        java.util.Map<String, GraphView.VisualNode> byId = new java.util.HashMap<>();
        for (GraphView.VisualNode n : graph.nodes()) {
            byId.put(n.id(), n);
        }
        for (GraphView.VisualEdge e : graph.edges()) {
            GraphView.VisualNode a = byId.get(e.from());
            GraphView.VisualNode b = byId.get(e.to());
            if (a == null || b == null) {
                continue;
            }
            double[] start = boundary(a, b.x(), b.y());
            double[] end = boundary(b, a.x(), a.y());
            sb.append("    <line x1=\"").append(fmt(start[0])).append("\" y1=\"").append(fmt(start[1]))
                    .append("\" x2=\"").append(fmt(end[0])).append("\" y2=\"").append(fmt(end[1]))
                    .append("\" stroke=\"#3a4160\" stroke-width=\"1.7\"")
                    .append(e.arrow() ? " marker-end=\"url(#arrow)\"" : "")
                    .append(" data-relations=\"").append(escapeAttr(String.join(",", e.relationIds())))
                    .append("\"/>\n");
        }

        for (GraphView.VisualNode n : graph.nodes()) {
            String rels = escapeAttr(String.join(",", n.relationIds()));
            String segs = escapeAttr(String.join(",", n.segmentIds()));
            sb.append("    <g class=\"node\" data-node=\"").append(escapeAttr(n.id()))
                    .append("\" data-relations=\"").append(rels)
                    .append("\" data-segments=\"").append(segs).append("\">\n");
            if ("PROP".equals(n.kind())) {
                sb.append("      <rect x=\"").append(fmt(n.x() - n.width() / 2))
                        .append("\" y=\"").append(fmt(n.y() - n.height() / 2))
                        .append("\" width=\"").append(fmt(n.width())).append("\" height=\"")
                        .append(fmt(n.height())).append("\" rx=\"5\" fill=\"#ffffff\" ")
                        .append("stroke=\"#3a4160\" stroke-width=\"1.6\"/>\n");
                sb.append("      <text x=\"").append(fmt(n.x())).append("\" y=\"")
                        .append(fmt(n.y() + 5)).append("\" text-anchor=\"middle\" font-size=\"14\" ")
                        .append("font-weight=\"600\" fill=\"#232a45\">")
                        .append(escape(n.label() == null ? "" : n.label())).append("</text>\n");
            } else if ("I".equals(n.relation())) {
                sb.append("      <rect x=\"").append(fmt(n.x() - 17)).append("\" y=\"")
                        .append(fmt(n.y() - 13)).append("\" width=\"34\" height=\"26\" rx=\"4\" ")
                        .append("fill=\"#ffffff\" stroke=\"#3a4160\" stroke-width=\"1.6\"/>\n");
                sb.append("      <text x=\"").append(fmt(n.x())).append("\" y=\"")
                        .append(fmt(n.y() + 6)).append("\" text-anchor=\"middle\" font-size=\"16\" ")
                        .append("font-weight=\"700\" fill=\"#232a45\">/</text>\n");
            } else {
                boolean solid = "S".equals(n.relation());
                sb.append("      <circle cx=\"").append(fmt(n.x())).append("\" cy=\"")
                        .append(fmt(n.y())).append("\" r=\"14\" fill=\"")
                        .append(solid ? "#3a4160" : "#ffffff")
                        .append("\" stroke=\"#3a4160\" stroke-width=\"")
                        .append(solid ? "1.2" : "1.8").append("\"/>\n");
                if ("J".equals(n.relation()) || "M".equals(n.relation())) {
                    sb.append("      <text x=\"").append(fmt(n.x())).append("\" y=\"")
                            .append(fmt(n.y() + 6)).append("\" text-anchor=\"middle\" font-size=\"17\" ")
                            .append("font-weight=\"700\" fill=\"")
                            .append(solid ? "#ffffff" : "#3a4160").append("\">+</text>\n");
                }
            }
            sb.append("    </g>\n");
        }
        sb.append("  </g>\n</svg>\n");
        return sb.toString();
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }

    /** Same centre-line/outline intersection used by the interactive graph. */
    private static double[] boundary(GraphView.VisualNode node, double towardX, double towardY) {
        double dx = towardX - node.x(), dy = towardY - node.y();
        if (dx == 0 && dy == 0) {
            return new double[]{node.x(), node.y()};
        }
        double scale;
        if ("PROP".equals(node.kind()) || "I".equals(node.relation())) {
            scale = Math.min(dx == 0 ? Double.POSITIVE_INFINITY : node.width() / 2 / Math.abs(dx),
                    dy == 0 ? Double.POSITIVE_INFINITY : node.height() / 2 / Math.abs(dy));
        } else {
            scale = 14 / Math.hypot(dx, dy);
        }
        return new double[]{node.x() + dx * scale, node.y() + dy * scale};
    }

    static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    static String escapeAttr(String s) {
        return escape(s);
    }

    public static List<String> legend() {
        return List.of(
                "S 支持：实心圆，箭头指向被支持命题",
                "A 反对：空心圆，箭头指向被反对者",
                "J 组合：带“+”圆，无向连线",
                "M 匹配：带“+”圆，箭头指向被匹配命题",
                "I 同一：矩形框内“/”");
    }
}
