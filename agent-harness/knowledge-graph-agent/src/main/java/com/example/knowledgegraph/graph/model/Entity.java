package com.example.knowledgegraph.graph.model;

import java.util.List;

/** 图中的一个实体（节点）。id 使用规范化名称。 */
public record Entity(
        String id, String name, String type, List<String> aliases, List<String> sourceRefs) {

    public Entity {
        aliases = List.copyOf(aliases);
        sourceRefs = List.copyOf(sourceRefs);
    }
}
