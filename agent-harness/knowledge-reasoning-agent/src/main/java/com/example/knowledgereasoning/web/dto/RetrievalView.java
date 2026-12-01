package com.example.knowledgereasoning.web.dto;

import java.util.List;

/** 一次检索的展示形态。 */
public record RetrievalView(String query, int topK, List<HitView> hits) {

    public RetrievalView {
        hits = List.copyOf(hits);
    }
}
