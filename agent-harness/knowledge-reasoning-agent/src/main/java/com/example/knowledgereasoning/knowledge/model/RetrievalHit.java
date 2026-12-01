package com.example.knowledgereasoning.knowledge.model;

import java.util.List;

/**
 * 一次检索命中。
 *
 * @param chunk 命中的知识块
 * @param score BM25 分数
 * @param matchedTerms 查询中在该块出现的词，用于解释“为什么命中”
 */
public record RetrievalHit(KnowledgeChunk chunk, double score, List<String> matchedTerms) {

    public RetrievalHit {
        matchedTerms = List.copyOf(matchedTerms);
    }
}
