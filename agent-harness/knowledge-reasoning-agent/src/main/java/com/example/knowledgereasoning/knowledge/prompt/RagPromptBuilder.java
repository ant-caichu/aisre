package com.example.knowledgereasoning.knowledge.prompt;

import com.example.knowledgereasoning.knowledge.model.KnowledgeChunk;
import com.example.knowledgereasoning.knowledge.model.RetrievalHit;
import java.util.ArrayList;
import java.util.List;

/**
 * 把检索结果拼成带编号来源的 user prompt。
 *
 * <p>system prompt 负责“只依据上下文、不足则说不知道、用 [n] 引用”的规则；
 * 这里只负责上下文编号与用户问题，保证引用编号和 {@link Citation} 一一对应。
 */
public final class RagPromptBuilder {

    public RagPrompt build(String question, List<RetrievalHit> hits) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question must not be blank");
        }
        if (hits == null) {
            throw new IllegalArgumentException("hits must not be null");
        }

        StringBuilder text = new StringBuilder();
        text.append("<retrieved_knowledge>\n");
        List<Citation> citations = new ArrayList<>(hits.size());

        if (hits.isEmpty()) {
            text.append("（未检索到相关知识）\n");
        } else {
            for (int i = 0; i < hits.size(); i++) {
                KnowledgeChunk chunk = hits.get(i).chunk();
                int index = i + 1;
                text.append('[')
                        .append(index)
                        .append("] 来源：")
                        .append(chunk.source())
                        .append("（标题：")
                        .append(chunk.title())
                        .append("；小节：")
                        .append(chunk.section())
                        .append("）\n")
                        .append(chunk.content())
                        .append("\n\n");
                citations.add(
                        new Citation(
                                index, chunk.source(), chunk.title(), chunk.section()));
            }
        }

        text.append("</retrieved_knowledge>\n\n用户问题：").append(question.trim());
        return new RagPrompt(text.toString(), List.copyOf(citations));
    }
}
