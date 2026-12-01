package com.example.knowledgereasoning.web.dto;

import java.util.List;

/** 单条检索命中的展示形态，保留分数与匹配词用于解释。 */
public record HitView(
        int rank,
        String chunkId,
        String docId,
        String title,
        String section,
        String source,
        double score,
        List<String> matchedTerms,
        String preview) {

    public HitView {
        matchedTerms = List.copyOf(matchedTerms);
    }
}
