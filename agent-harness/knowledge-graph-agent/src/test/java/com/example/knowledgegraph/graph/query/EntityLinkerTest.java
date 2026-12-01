package com.example.knowledgegraph.graph.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.example.knowledgegraph.graph.extract.ExtractedEntity;
import com.example.knowledgegraph.graph.extract.ExtractedRelation;
import com.example.knowledgegraph.graph.model.EntityMatch;
import com.example.knowledgegraph.graph.model.KnowledgeGraph;
import com.example.knowledgegraph.graph.store.GraphBuilder;
import com.example.knowledgegraph.graph.store.GraphStore;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class EntityLinkerTest {

    private static KnowledgeGraph graph() {
        return new GraphBuilder()
                .build(
                        List.of(
                                new ExtractedEntity("保价服务", "服务", List.of("保价")),
                                new ExtractedEntity("丢件", "事件", List.of()),
                                new ExtractedEntity("保价赔付", "动作", List.of()),
                                new ExtractedEntity("电子发票", "单据", List.of("发票")),
                                new ExtractedEntity("抬头", "属性", List.of()),
                                new ExtractedEntity("运费险", "凭证", List.of())),
                        List.of(
                                new ExtractedRelation(
                                        "丢件", "触发", "保价赔付", "证据", "s")));
    }

    private final EntityLinker linker = new EntityLinker(new GraphStore(graph()));

    @Test
    void linksByAliasAndName() {
        List<EntityMatch> matches = linker.link("保价丢件怎么赔", 3);

        assertThat(matches).extracting(match -> match.entity().name())
                .containsExactly("保价服务", "丢件");
        assertThat(matches.get(0).method()).isEqualTo("alias");
        assertThat(matches.get(0).matchedText()).isEqualTo("保价");
        assertThat(matches.get(1).method()).isEqualTo("name");
    }

    @Test
    void prefersLongestEntityOverAlias() {
        List<EntityMatch> matches = linker.link("保价赔付需要什么", 3);

        assertThat(matches).extracting(match -> match.entity().name())
                .containsExactly("保价赔付");
    }

    @Test
    void linksMultipleEntitiesInOrder() {
        List<EntityMatch> matches = linker.link("电子发票抬头错了", 3);

        assertThat(matches).extracting(match -> match.entity().name())
                .containsExactly("电子发票", "抬头");
    }

    @Test
    void limitsNumberOfSeeds() {
        assertThat(linker.link("保价赔付 电子发票 抬头", 1)).hasSize(1);
    }

    @Test
    void returnsEmptyWhenNothingMatches() {
        assertThat(linker.link("今天天气怎么样", 3)).isEmpty();
    }

    @Test
    void fallsBackToBigramOverlap() {
        List<EntityMatch> matches = linker.link("运费保险怎么退", 3);

        assertThat(matches).extracting(match -> match.entity().name())
                .contains("运费险");
        assertThat(matches.get(0).method()).isEqualTo("bigram");
    }

    @Test
    void ignoresAliasesThatNormalizeToEmpty() {
        KnowledgeGraph graph =
                new GraphBuilder()
                        .build(
                                List.of(
                                        new ExtractedEntity(
                                                "保价服务", "服务", List.of("，"))),
                                List.of());
        EntityLinker punctuationLinker = new EntityLinker(new GraphStore(graph));

        assertTimeoutPreemptively(
                Duration.ofSeconds(2),
                () ->
                        assertThat(punctuationLinker.link("保价", 3))
                                .extracting(match -> match.entity().name())
                                .contains("保价服务"));
    }

    @Test
    void bigramTokenizerProducesChineseBigrams() {
        assertThat(BigramTokenizer.bigrams("保价丢件"))
                .contains("保价", "价丢", "丢件");
        assertThat(BigramTokenizer.bigrams("PLUS会员"))
                .contains("plus", "会员");
    }
}
