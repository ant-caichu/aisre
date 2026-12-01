package com.example.knowledgegraph.corpus;

import java.util.List;

/** 一篇知识文档：front matter 元数据 + 按 ## 切好的 section。 */
public record CorpusDocument(
        String id, String source, String title, List<CorpusSection> sections) {

    public CorpusDocument {
        sections = List.copyOf(sections);
    }
}
