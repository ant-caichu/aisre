package com.example.knowledgegraph.graph.extract;

/** 抽取器输出的关系候选；source/target 用名称或别名，由 GraphBuilder 解析。 */
public record ExtractedRelation(
        String source, String relation, String target, String evidence, String sourceRef) {}
