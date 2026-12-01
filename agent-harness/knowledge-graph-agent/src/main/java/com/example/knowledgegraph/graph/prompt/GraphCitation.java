package com.example.knowledgegraph.graph.prompt;

/** prompt 中一条关系事实的编号与溯源信息。 */
public record GraphCitation(
        int index,
        String subject,
        String predicate,
        String object,
        String evidence,
        String source) {}
