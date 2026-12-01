package com.example.knowledgereasoning.web.dto;

import com.example.knowledgereasoning.knowledge.prompt.Citation;
import java.util.List;

/** 阻塞问答响应：答案 + 引用 + 本次检索。 */
public record ChatResponse(
        String sessionId, String answer, List<Citation> citations, RetrievalView retrieval) {

    public ChatResponse {
        citations = List.copyOf(citations);
    }
}
