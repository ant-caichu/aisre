package com.example.knowledgegraph.graph.extract;

import java.util.List;

/** 抽取器输出的实体候选（尚未分配图 id）。 */
public record ExtractedEntity(String name, String type, List<String> aliases) {

    public ExtractedEntity {
        aliases = List.copyOf(aliases);
    }
}
