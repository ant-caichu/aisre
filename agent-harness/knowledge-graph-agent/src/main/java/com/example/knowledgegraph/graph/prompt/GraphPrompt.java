package com.example.knowledgegraph.graph.prompt;

import java.util.List;

/** 带编号图事实的 user prompt 与引用列表。 */
public record GraphPrompt(String text, List<GraphCitation> citations) {

    public GraphPrompt {
        citations = List.copyOf(citations);
    }
}
