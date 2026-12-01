package com.example.knowledgegraph.graph.extract;

import java.util.List;

/** 单篇文档的抽取结果。 */
public record ExtractionResult(
        List<ExtractedEntity> entities, List<ExtractedRelation> relations) {

    public ExtractionResult {
        entities = List.copyOf(entities);
        relations = List.copyOf(relations);
    }
}
