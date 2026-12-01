package com.example.knowledgereasoning.reasoning;

import com.example.knowledgereasoning.knowledge.prompt.Citation;
import java.util.List;

/** 答案 + 引用 + 本次检索结果。 */
public record KnowledgeAnswer(
        String answer, List<Citation> citations, RetrievalResult retrieval) {

    public KnowledgeAnswer {
        citations = List.copyOf(citations);
    }
}
