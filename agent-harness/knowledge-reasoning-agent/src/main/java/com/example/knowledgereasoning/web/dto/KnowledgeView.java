package com.example.knowledgereasoning.web.dto;

import java.util.List;

/** /api/knowledge 响应。 */
public record KnowledgeView(List<DocumentView> documents, int chunkCount) {

    public KnowledgeView {
        documents = List.copyOf(documents);
    }
}
