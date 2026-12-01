package com.example.knowledgereasoning.knowledge.prompt;

import java.util.List;

/** 带编号来源的 user prompt 与引用列表。 */
public record RagPrompt(String text, List<Citation> citations) {

    public RagPrompt {
        citations = List.copyOf(citations);
    }
}
