package com.example.knowledgegraph.graph.model;

/** 问题中命中的一个实体，method 为 name/alias/bigram。 */
public record EntityMatch(Entity entity, String matchedText, String method) {}
