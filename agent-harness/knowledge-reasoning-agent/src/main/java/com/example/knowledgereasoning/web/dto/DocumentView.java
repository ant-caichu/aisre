package com.example.knowledgereasoning.web.dto;

import java.util.List;

/** /api/knowledge 中的文档摘要。 */
public record DocumentView(
        String docId, String title, List<String> keywords, List<SectionView> sections) {

    public DocumentView {
        keywords = List.copyOf(keywords);
        sections = List.copyOf(sections);
    }
}
