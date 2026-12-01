package com.example.knowledgegraph.graph.model;

import java.util.List;

/** 一条 seed → node 的路径，edgeIds 与 nodeIds 间隔对应。 */
public record GraphPath(List<String> nodeIds, List<String> edgeIds) {

    public GraphPath {
        nodeIds = List.copyOf(nodeIds);
        edgeIds = List.copyOf(edgeIds);
    }
}
