package com.example.knowledgereasoning.reasoning;

import com.example.knowledgereasoning.knowledge.model.RetrievalHit;
import java.util.List;

/** 一次检索的完整结果，供 API 与 SSE 展示。 */
public record RetrievalResult(String query, int topK, List<RetrievalHit> hits) {

    public RetrievalResult {
        hits = List.copyOf(hits);
    }
}
