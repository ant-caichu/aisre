package com.example.knowledgegraph.graph.model;

import java.util.List;

/** 一次图查询的完整结果。 */
public record GraphQueryResult(
        List<EntityMatch> seeds,
        List<Entity> nodes,
        List<Relation> edges,
        List<GraphPath> paths,
        boolean truncated,
        int hops) {

    public GraphQueryResult {
        seeds = List.copyOf(seeds);
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
        paths = List.copyOf(paths);
    }
}
