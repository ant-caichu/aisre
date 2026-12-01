package com.example.knowledgegraph.web.dto;

import java.util.List;

/** 子图节点展示形态。 */
public record GraphNodeView(
        String id,
        String name,
        String type,
        List<String> aliases,
        int degree,
        boolean seed) {

    public GraphNodeView {
        aliases = List.copyOf(aliases);
    }
}
