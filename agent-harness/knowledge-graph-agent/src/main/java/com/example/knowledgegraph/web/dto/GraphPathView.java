package com.example.knowledgegraph.web.dto;

import java.util.List;

/** 路径展示形态：节点名链 + 关系 id 链。 */
public record GraphPathView(List<String> nodes, List<String> edges) {

    public GraphPathView {
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
    }
}
