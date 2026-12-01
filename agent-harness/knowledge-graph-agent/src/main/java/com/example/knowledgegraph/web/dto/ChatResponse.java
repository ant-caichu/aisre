package com.example.knowledgegraph.web.dto;

import com.example.knowledgegraph.graph.prompt.GraphCitation;
import java.util.List;

/** 阻塞问答响应：答案 + 图引用 + 本次子图。 */
public record ChatResponse(
        String sessionId,
        String answer,
        List<GraphCitation> citations,
        GraphView graph) {

    public ChatResponse {
        citations = List.copyOf(citations);
    }
}
