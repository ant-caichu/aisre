package com.example.knowledgereasoning.knowledge.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.knowledgereasoning.knowledge.model.KnowledgeChunk;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MarkdownKnowledgeLoaderTest {

    private static final String PRICE_GUARD =
            """
            ---
            id: price-guard
            title: 保价与声明价值赔付规则
            keywords: 保价, 赔付, 丢件
            ---
            ## 适用场景
            保价服务适用于声明价值超过 1000 元的订单。

            ## 赔付标准
            丢件按声明价值赔付，最高不超过声明价值。
            """;

    private final MarkdownKnowledgeLoader loader = new MarkdownKnowledgeLoader();

    @Test
    void parsesFrontMatterAndSplitsSections() {
        List<KnowledgeChunk> chunks = loader.parse("knowledge/price-guard.md", PRICE_GUARD);

        assertThat(chunks).hasSize(2);
        KnowledgeChunk first = chunks.get(0);
        assertThat(first.chunkId()).isEqualTo("price-guard#1");
        assertThat(first.docId()).isEqualTo("price-guard");
        assertThat(first.title()).isEqualTo("保价与声明价值赔付规则");
        assertThat(first.section()).isEqualTo("适用场景");
        assertThat(first.source()).isEqualTo("knowledge/price-guard.md#适用场景");
        assertThat(first.keywords()).containsExactly("保价", "赔付", "丢件");
        assertThat(first.content()).contains("声明价值超过 1000 元");

        assertThat(chunks.get(1).chunkId()).isEqualTo("price-guard#2");
        assertThat(chunks.get(1).section()).isEqualTo("赔付标准");
        assertThat(chunks.get(1).content()).contains("丢件按声明价值赔付");
    }

    @Test
    void documentWithoutSectionsBecomesSingleChunk() {
        String markdown =
                """
                ---
                id: plain
                title: 无小节文档
                ---
                这是一段没有二级标题的正文。
                """;

        List<KnowledgeChunk> chunks = loader.parse("knowledge/plain.md", markdown);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).chunkId()).isEqualTo("plain#1");
        assertThat(chunks.get(0).section()).isEqualTo("正文");
        assertThat(chunks.get(0).source()).isEqualTo("knowledge/plain.md#正文");
        assertThat(chunks.get(0).keywords()).isEmpty();
    }

    @Test
    void skipsEmptySectionsAndKeepsStableIndexes() {
        String markdown =
                """
                ---
                id: sparse
                title: 稀疏文档
                ---
                ## 空小节

                ## 有内容
                这里是正文。
                """;

        List<KnowledgeChunk> chunks = loader.parse("knowledge/sparse.md", markdown);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).chunkId()).isEqualTo("sparse#1");
        assertThat(chunks.get(0).section()).isEqualTo("有内容");
    }

    @Test
    void acceptsChineseCommaInKeywords() {
        String markdown =
                """
                ---
                id: comma
                title: 逗号测试
                keywords: 保价，赔付，丢件
                ---
                正文。
                """;

        List<KnowledgeChunk> chunks = loader.parse("knowledge/comma.md", markdown);

        assertThat(chunks.get(0).keywords()).containsExactly("保价", "赔付", "丢件");
    }

    @Test
    void rejectsMissingFrontMatter() {
        assertThatThrownBy(() -> loader.parse("knowledge/bad.md", "## 只有正文\n内容"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("front matter");
    }

    @Test
    void rejectsMissingId() {
        String markdown =
                """
                ---
                title: 没有 id
                ---
                正文。
                """;

        assertThatThrownBy(() -> loader.parse("knowledge/no-id.md", markdown))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("id");
    }

    @Test
    void rejectsEmptyBody() {
        String markdown =
                """
                ---
                id: empty
                title: 空文档
                ---
                """;

        assertThatThrownBy(() -> loader.parse("knowledge/empty.md", markdown))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("empty");
    }

    @Test
    void parseAllRejectsDuplicateDocumentIds() {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("knowledge/a.md", PRICE_GUARD);
        sources.put("knowledge/b.md", PRICE_GUARD);

        assertThatThrownBy(() -> loader.parseAll(sources))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate");
    }

    @Test
    void parseAllPreservesInputOrder() {
        String other =
                """
                ---
                id: other
                title: 另一篇
                ---
                另一段正文。
                """;
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("knowledge/price-guard.md", PRICE_GUARD);
        sources.put("knowledge/other.md", other);

        List<KnowledgeChunk> chunks = loader.parseAll(sources);

        assertThat(chunks).hasSize(3);
        assertThat(chunks).extracting(KnowledgeChunk::docId)
                .containsExactly("price-guard", "price-guard", "other");
    }
}
