package com.example.knowledgereasoning.knowledge.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.knowledgereasoning.knowledge.model.KnowledgeChunk;
import com.example.knowledgereasoning.knowledge.model.RetrievalHit;
import java.util.List;
import org.junit.jupiter.api.Test;

class RagPromptBuilderTest {

    private final RagPromptBuilder builder = new RagPromptBuilder();

    private static RetrievalHit hit(
            String docId, int index, String title, String section, String content, double score) {
        KnowledgeChunk chunk =
                new KnowledgeChunk(
                        docId + "#" + index,
                        docId,
                        title,
                        section,
                        "knowledge/" + docId + ".md#" + section,
                        List.of(),
                        content);
        return new RetrievalHit(chunk, score, List.of("保价"));
    }

    @Test
    void numbersHitsAndBuildsCitations() {
        List<RetrievalHit> hits =
                List.of(
                        hit(
                                "price-guard", 2, "保价与声明价值赔付规则", "赔付标准",
                                "丢件按声明价值赔付，最高不超过声明价值。", 3.42),
                        hit(
                                "invoice", 2, "电子发票开具规则", "抬头与税号",
                                "企业抬头必须填写完整企业名称和纳税人识别号。", 1.25));

        RagPrompt prompt = builder.build("保价丢件怎么赔？", hits);

        assertThat(prompt.text())
                .contains("<retrieved_knowledge>")
                .contains("[1] 来源：knowledge/price-guard.md#赔付标准")
                .contains("标题：保价与声明价值赔付规则")
                .contains("小节：赔付标准")
                .contains("丢件按声明价值赔付")
                .contains("[2] 来源：knowledge/invoice.md#抬头与税号")
                .contains("</retrieved_knowledge>")
                .contains("用户问题：保价丢件怎么赔？");

        assertThat(prompt.citations()).hasSize(2);
        Citation first = prompt.citations().get(0);
        assertThat(first.index()).isEqualTo(1);
        assertThat(first.source()).isEqualTo("knowledge/price-guard.md#赔付标准");
        assertThat(first.title()).isEqualTo("保价与声明价值赔付规则");
        assertThat(first.section()).isEqualTo("赔付标准");
        assertThat(prompt.citations().get(1).index()).isEqualTo(2);
    }

    @Test
    void noHitsExplainsNoKnowledge() {
        RagPrompt prompt = builder.build("今天天气怎么样？", List.of());

        assertThat(prompt.text()).contains("（未检索到相关知识）");
        assertThat(prompt.text()).contains("用户问题：今天天气怎么样？");
        assertThat(prompt.citations()).isEmpty();
    }

    @Test
    void trimsQuestion() {
        RagPrompt prompt = builder.build("  保价怎么赔？  ", List.of());

        assertThat(prompt.text()).endsWith("用户问题：保价怎么赔？");
    }

    @Test
    void rejectsBlankQuestion() {
        assertThatThrownBy(() -> builder.build("  ", List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("question");
    }

    @Test
    void rejectsNullHits() {
        assertThatThrownBy(() -> builder.build("问题", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("hits");
    }
}
