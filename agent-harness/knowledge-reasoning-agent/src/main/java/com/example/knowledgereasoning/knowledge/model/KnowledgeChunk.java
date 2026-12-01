package com.example.knowledgereasoning.knowledge.model;

import java.util.List;

/**
 * 知识库中的一个检索单元（一个 Markdown 二级小节）。
 *
 * @param chunkId 稳定编号，形如 {@code price-guard#1}
 * @param docId 文档 id，来自 front matter
 * @param title 文档标题
 * @param section 小节标题；无小节时为“正文”
 * @param source 可追溯来源，形如 {@code knowledge/price-guard.md#赔付标准}
 * @param keywords front matter 中的关键词
 * @param content 小节正文
 */
public record KnowledgeChunk(
        String chunkId,
        String docId,
        String title,
        String section,
        String source,
        List<String> keywords,
        String content) {

    public KnowledgeChunk {
        keywords = List.copyOf(keywords);
    }
}
