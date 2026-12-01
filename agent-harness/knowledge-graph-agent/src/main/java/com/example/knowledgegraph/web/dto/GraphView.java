package com.example.knowledgegraph.web.dto;

import java.util.List;

/** 一次图查询（或整图概览）的展示形态。 */
public record GraphView(
        List<String> seedIds,
        List<GraphNodeView> nodes,
        List<GraphEdgeView> edges,
        List<GraphPathView> paths,
        boolean truncated,
        int hops) {

    public GraphView {
        seedIds = List.copyOf(seedIds);
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
        paths = List.copyOf(paths);
    }
}
