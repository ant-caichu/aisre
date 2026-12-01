package com.example.knowledgegraph.web.dto;

/** 子图关系展示形态，带证据与来源。 */
public record GraphEdgeView(
        String id,
        String subject,
        String predicate,
        String object,
        String evidence,
        String source) {}
