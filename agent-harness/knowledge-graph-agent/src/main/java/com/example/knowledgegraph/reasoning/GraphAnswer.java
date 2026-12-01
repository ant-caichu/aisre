package com.example.knowledgegraph.reasoning;

import com.example.knowledgegraph.graph.model.GraphQueryResult;
import com.example.knowledgegraph.graph.prompt.GraphCitation;
import java.util.List;

/** 答案 + 图引用 + 本次查询子图。 */
public record GraphAnswer(
        String answer, List<GraphCitation> citations, GraphQueryResult graph) {

    public GraphAnswer {
        citations = List.copyOf(citations);
    }
}
