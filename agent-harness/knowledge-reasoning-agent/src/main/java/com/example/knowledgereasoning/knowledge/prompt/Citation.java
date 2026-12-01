package com.example.knowledgereasoning.knowledge.prompt;

/** prompt 中的来源编号，与答案里的 {@code [n]} 对应。 */
public record Citation(int index, String source, String title, String section) {}
