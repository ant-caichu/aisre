package com.example.knowledgegraph.graph.extract;

import com.example.knowledgegraph.graph.model.KnowledgeGraph;
import java.util.Map;

/** 建图结果：图 + 实际使用的模式 + 每篇文档的抽取模式 + 是否来自缓存。 */
public record GraphBuildResult(
        KnowledgeGraph graph,
        String mode,
        Map<String, String> documentModes,
        boolean fromCache) {

    public GraphBuildResult {
        documentModes = Map.copyOf(documentModes);
    }
}
