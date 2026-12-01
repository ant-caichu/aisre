package com.example.knowledgegraph.corpus;

/** 文档中的一个 Markdown 二级小节；sourceRef 用于关系证据溯源。 */
public record CorpusSection(String section, String sourceRef, String text) {}
