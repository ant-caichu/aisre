package com.example.knowledgegraph.graph.extract;

import java.util.List;

/** graph.json 的内容：语料 hash + 抽取模式 + 原始抽取结果。 */
public record GraphCache(
        String corpusHash,
        String mode,
        String extractedAt,
        List<ExtractedEntity> entities,
        List<ExtractedRelation> relations) {

    public GraphCache {
        entities = List.copyOf(entities);
        relations = List.copyOf(relations);
    }
}
