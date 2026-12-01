package com.example.knowledgegraph.graph.extract;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.knowledgegraph.corpus.CorpusDocument;
import com.example.knowledgegraph.corpus.MarkdownCorpusLoader;
import java.util.List;
import org.junit.jupiter.api.Test;

class RuleGraphExtractorTest {

    private final MarkdownCorpusLoader loader = new MarkdownCorpusLoader();
    private final RuleGraphExtractor extractor =
            new RuleGraphExtractor(EntityDictionary.defaults());

    @Test
    void extractsFactBulletsWithEvidenceAndSource() {
        CorpusDocument document =
                loader.parse(
                        "knowledge/claim.md",
                        """
                        ---
                        id: claim
                        title: 理赔
                        ---
                        ## 关系事实
                        - 保价服务 | 适用于 | 高价值订单 | 保价服务适用于高价值订单。
                        - 丢件 | 触发 | 保价赔付 | 丢件触发保价赔付。
                        """);

        ExtractionResult result = extractor.extract(document);

        assertThat(result.relations()).hasSize(2);
        ExtractedRelation first = result.relations().get(0);
        assertThat(first.source()).isEqualTo("保价服务");
        assertThat(first.relation()).isEqualTo("适用于");
        assertThat(first.target()).isEqualTo("高价值订单");
        assertThat(first.evidence()).isEqualTo("保价服务适用于高价值订单。");
        assertThat(first.sourceRef()).isEqualTo("knowledge/claim.md#关系事实");
        assertThat(result.entities()).extracting(ExtractedEntity::name)
                .contains("保价服务", "高价值订单", "丢件", "保价赔付");
    }

    @Test
    void extractsRelationsFromNaturalLanguageSentences() {
        CorpusDocument document =
                loader.parse(
                        "knowledge/claim.md",
                        """
                        ---
                        id: claim
                        title: 理赔
                        ---
                        ## 保价链路
                        丢件触发保价赔付。保价赔付需要购买凭证。
                        """);

        ExtractionResult result = extractor.extract(document);

        assertThat(result.relations())
                .extracting(ExtractedRelation::source, ExtractedRelation::relation, ExtractedRelation::target)
                .contains(
                        org.assertj.core.groups.Tuple.tuple("丢件", "触发", "保价赔付"),
                        org.assertj.core.groups.Tuple.tuple("保价赔付", "需要", "购买凭证"));
        assertThat(result.relations().get(0).sourceRef())
                .isEqualTo("knowledge/claim.md#保价链路");
    }

    @Test
    void dropsRelationsWithUnknownEndpoint() {
        CorpusDocument document =
                loader.parse(
                        "knowledge/bad.md",
                        """
                        ---
                        id: bad
                        title: 未知
                        ---
                        ## 正文
                        未知实体触发保价赔付。
                        """);

        ExtractionResult result = extractor.extract(document);

        assertThat(result.relations()).isEmpty();
    }

    @Test
    void deduplicatesRepeatedFacts() {
        CorpusDocument document =
                loader.parse(
                        "knowledge/dup.md",
                        """
                        ---
                        id: dup
                        title: 重复
                        ---
                        ## 关系事实
                        - 丢件 | 触发 | 保价赔付 | 丢件触发保价赔付。
                        - 丢件 | 触发 | 保价赔付 | 丢件触发保价赔付。
                        """);

        ExtractionResult result = extractor.extract(document);

        assertThat(result.relations()).hasSize(1);
        assertThat(result.entities()).extracting(ExtractedEntity::name).hasSize(2);
    }

    @Test
    void returnsEmptyForDocumentWithoutFacts() {
        CorpusDocument document =
                loader.parse(
                        "knowledge/empty.md",
                        """
                        ---
                        id: empty
                        title: 空
                        ---
                        ## 正文
                        这是一段没有关系词的说明。
                        """);

        assertThat(extractor.extract(document).relations()).isEmpty();
    }

    @Test
    void allExtractedRelationsUseKnownEntities() {
        CorpusDocument document =
                loader.parse(
                        "knowledge/flow.md",
                        """
                        ---
                        id: flow
                        title: 流程
                        ---
                        ## 关系事实
                        - 电子发票 | 需要 | 抬头 | 电子发票需要抬头。
                        - 抬头错误 | 触发 | 红冲 | 抬头错误触发红冲。
                        """);

        ExtractionResult result = extractor.extract(document);

        List<String> names = result.entities().stream().map(ExtractedEntity::name).toList();
        assertThat(names).contains("电子发票", "抬头", "抬头错误", "红冲");
        assertThat(result.relations()).hasSize(2);
    }
}
