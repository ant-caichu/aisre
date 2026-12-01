package com.example.knowledgegraph.graph.model;

/** 图中的一条有向关系（边），evidence/sourceRef 用于引用与溯源。 */
public record Relation(
        String id,
        String subjectId,
        String predicate,
        String objectId,
        String evidence,
        String sourceRef,
        double confidence) {}
