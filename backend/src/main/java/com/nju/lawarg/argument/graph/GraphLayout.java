package com.nju.lawarg.argument.graph;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 分层布局：前提在下、结论在上。匹配关系指向被匹配的一般判断的边为“并列边”，
 * 同层并相邻排布（§6.3.4）。布局只产生坐标，不改变语义结构。
 */
public final class GraphLayout {

    private static final double SLOT_W = 104;
    private static final double LEVEL_H = 80;
    private static final double PAD = 40;
    private static final double PROP_W = 78;
    private static final double PROP_H = 42;
    private static final double REL_R = 14;

    public GraphView layout(GraphView graph) {
        List<GraphView.VisualNode> nodes = graph.nodes();
        if (nodes.isEmpty()) {
            return GraphView.empty();
        }
        Map<String, GraphView.VisualNode> byId = new LinkedHashMap<>();
        for (GraphView.VisualNode n : nodes) {
            byId.put(n.id(), n);
        }
        Map<String, List<GraphView.VisualEdge>> outgoing = new HashMap<>();
        Map<String, List<GraphView.VisualEdge>> incoming = new HashMap<>();
        Map<String, Integer> indegree = new HashMap<>();
        for (GraphView.VisualNode n : nodes) {
            outgoing.put(n.id(), new ArrayList<>());
            incoming.put(n.id(), new ArrayList<>());
            indegree.put(n.id(), 0);
        }
        for (GraphView.VisualEdge e : graph.edges()) {
            if (!byId.containsKey(e.from()) || !byId.containsKey(e.to())) {
                continue;
            }
            outgoing.get(e.from()).add(e);
            incoming.get(e.to()).add(e);
            indegree.merge(e.to(), 1, Integer::sum);
        }

        Map<String, Integer> level = new HashMap<>();
        for (GraphView.VisualNode n : nodes) {
            level.put(n.id(), 0);
        }
        ArrayDeque<String> queue = new ArrayDeque<>();
        for (GraphView.VisualNode n : nodes) {
            if (indegree.get(n.id()) == 0) {
                queue.add(n.id());
            }
        }
        int settled = 0;
        while (!queue.isEmpty()) {
            String u = queue.poll();
            settled++;
            for (GraphView.VisualEdge e : outgoing.getOrDefault(u, List.of())) {
                int want = level.get(u) + (e.lateral() ? 0 : 1);
                if (want > level.get(e.to())) {
                    level.put(e.to(), want);
                }
                if (indegree.merge(e.to(), -1, Integer::sum) == 0) {
                    queue.add(e.to());
                }
            }
        }
        boolean layered = settled == nodes.size();
        if (!layered) {
            // 存在语义环时按索引降级分层，仍保留列表与表达式
            int i = 0;
            for (GraphView.VisualNode n : nodes) {
                level.put(n.id(), i++ % 4);
            }
        }

        Map<String, String> partnerOf = new HashMap<>();
        for (GraphView.VisualEdge e : graph.edges()) {
            if (e.lateral()) {
                partnerOf.put(e.from(), e.to());
            }
        }

        int maxLevel = 0;
        for (int l : level.values()) {
            maxLevel = Math.max(maxLevel, l);
        }
        List<List<Unit>> units = new ArrayList<>();
        for (int i = 0; i <= maxLevel; i++) {
            units.add(new ArrayList<>());
        }
        Map<String, Boolean> localUsed = new HashMap<>();
        for (GraphView.VisualNode n : nodes) {
            if (Boolean.TRUE.equals(localUsed.get(n.id()))) {
                continue;
            }
            localUsed.put(n.id(), true);
            List<GraphView.VisualNode> members = new ArrayList<>(List.of(n));
            String pid = partnerOf.get(n.id());
            if (pid != null && byId.containsKey(pid) && level.get(pid).equals(level.get(n.id()))
                    && !Boolean.TRUE.equals(localUsed.get(pid))) {
                localUsed.put(pid, true);
                members.add(byId.get(pid));
            }
            units.get(level.get(n.id())).add(new Unit(members, members.size() > 1 ? 1.72 : 1));
        }
        Map<String, Unit> unitByNode = new HashMap<>();
        for (List<Unit> layer : units) {
            for (Unit u : layer) {
                for (GraphView.VisualNode m : u.members) {
                    unitByNode.put(m.id(), u);
                }
            }
        }
        for (List<Unit> layer : units) {
            place(layer);
        }
        for (int iteration = 0; iteration < 6; iteration++) {
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i <= maxLevel; i++) {
                order.add(i);
            }
            if (iteration % 2 != 0) {
                java.util.Collections.reverse(order);
            }
            for (int l : order) {
                for (Unit u : units.get(l)) {
                    double sum = 0;
                    int count = 0;
                    for (GraphView.VisualNode m : u.members) {
                        for (GraphView.VisualEdge e : incoming.getOrDefault(m.id(), List.of())) {
                            Unit other = unitByNode.get(e.from());
                            if (other != null) {
                                sum += other.x;
                                count++;
                            }
                        }
                        for (GraphView.VisualEdge e : outgoing.getOrDefault(m.id(), List.of())) {
                            Unit other = unitByNode.get(e.to());
                            if (other != null) {
                                sum += other.x;
                                count++;
                            }
                        }
                    }
                    if (count > 0) {
                        u.x = sum / count;
                    }
                }
                units.get(l).sort(Comparator.comparingDouble(u -> u.x));
                place(units.get(l));
            }
        }

        double maxWidth = 0;
        for (List<Unit> layer : units) {
            maxWidth = Math.max(maxWidth, widthOf(layer));
        }
        for (List<Unit> layer : units) {
            double x = (maxWidth - widthOf(layer)) / 2;
            for (Unit u : layer) {
                u.x = x;
                x += SLOT_W * u.span;
            }
        }

        List<GraphView.VisualNode> positioned = new ArrayList<>(nodes.size());
        for (GraphView.VisualNode n : nodes) {
            Unit u = unitByNode.get(n.id());
            if (u == null) {
                u = new Unit(List.of(n), 1);
            }
            int idx = u.members.indexOf(n);
            double offset = idx <= 0 ? SLOT_W / 2 : SLOT_W * 1.28;
            double cx = PAD + u.x + offset;
            double cy = PAD + (maxLevel - level.get(n.id())) * LEVEL_H + PROP_H / 2;
            boolean prop = "PROP".equals(n.kind());
            double w = prop ? PROP_W : ("I".equals(n.relation()) ? 34 : REL_R * 2 + 4);
            double h = prop ? PROP_H : ("I".equals(n.relation()) ? 26 : REL_R * 2 + 4);
            positioned.add(new GraphView.VisualNode(n.id(), n.kind(), n.relation(), n.label(),
                    cx, cy, w, h, n.relationIds(), n.segmentIds()));
        }
        int width = (int) Math.ceil(PAD * 2 + maxWidth);
        int height = (int) Math.ceil(PAD * 2 + maxLevel * LEVEL_H + PROP_H + 24);
        return new GraphView(width, height, layered, positioned, graph.edges());
    }

    private static void place(List<Unit> layer) {
        double x = 0;
        for (Unit u : layer) {
            u.x = x;
            x += SLOT_W * u.span;
        }
    }

    private static double widthOf(List<Unit> layer) {
        double w = 0;
        for (Unit u : layer) {
            w += SLOT_W * u.span;
        }
        return w;
    }

    private static final class Unit {
        final List<GraphView.VisualNode> members;
        final double span;
        double x;

        Unit(List<GraphView.VisualNode> members, double span) {
            this.members = members;
            this.span = span;
        }
    }
}
