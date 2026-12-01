package com.example.knowledgegraph.corpus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MarkdownCorpusLoaderTest {

    private static final String PRICE_GUARD =
            """
            ---
            id: price-guard
            title: 保价与声明价值赔付规则
            keywords: 保价, 赔付, 丢件
            ---
            ## 适用场景
            保价服务适用于高价值订单。

            ## 赔付标准
            丢件触发保价赔付，需要购买凭证。
            """;

    private final MarkdownCorpusLoader loader = new MarkdownCorpusLoader();

    @Test
    void parsesFrontMatterAndSections() {
        CorpusDocument document = loader.parse("knowledge/price-guard.md", PRICE_GUARD);

        assertThat(document.id()).isEqualTo("price-guard");
        assertThat(document.source()).isEqualTo("knowledge/price-guard.md");
        assertThat(document.title()).isEqualTo("保价与声明价值赔付规则");
        assertThat(document.sections()).hasSize(2);

        CorpusSection first = document.sections().get(0);
        assertThat(first.section()).isEqualTo("适用场景");
        assertThat(first.sourceRef()).isEqualTo("knowledge/price-guard.md#适用场景");
        assertThat(first.text()).contains("保价服务适用于高价值订单");

        assertThat(document.sections().get(1).section()).isEqualTo("赔付标准");
        assertThat(document.sections().get(1).text()).contains("购买凭证");
    }

    @Test
    void documentWithoutSectionsBecomesSingleBodySection() {
        String markdown =
                """
                ---
                id: plain
                title: 无小节文档
                ---
                保价服务适用于高价值订单。
                """;

        CorpusDocument document = loader.parse("knowledge/plain.md", markdown);

        assertThat(document.sections()).hasSize(1);
        assertThat(document.sections().get(0).section()).isEqualTo("正文");
        assertThat(document.sections().get(0).sourceRef()).isEqualTo("knowledge/plain.md#正文");
        assertThat(document.sections().get(0).text()).contains("高价值订单");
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
    void rejectsMissingFrontMatter() {
        assertThatThrownBy(() -> loader.parse("knowledge/bad.md", "## 只有正文\n内容"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("front matter");
    }

    @Test
    void parseAllRejectsDuplicateIds() {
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

        List<CorpusDocument> documents = loader.parseAll(sources);

        assertThat(documents).extracting(CorpusDocument::id)
                .containsExactly("price-guard", "other");
    }
}
