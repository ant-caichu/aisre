package com.example.knowledgereasoning.web.dto;

/** /api/knowledge 中的小节摘要。 */
public record SectionView(String chunkId, String section, String source, String preview) {}
