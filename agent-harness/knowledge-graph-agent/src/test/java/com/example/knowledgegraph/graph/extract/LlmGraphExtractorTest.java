package com.example.knowledgegraph.graph.extract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.knowledgegraph.corpus.CorpusDocument;
import com.example.knowledgegraph.corpus.MarkdownCorpusLoader;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.AssistantMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class LlmGraphExtractorTest {

    private ReActAgent agent;
    private LlmGraphExtractor extractor;
    private CorpusDocument document;

    @BeforeEach
    void setUp() {
        agent = mock(ReActAgent.class);
        extractor = new LlmGraphExtractor(agent, new ObjectMapper(), 5);
        document =
                new MarkdownCorpusLoader()
                        .parse(
                                "knowledge/claim.md",
                                """
                                ---
                                id: claim
                                title: 理赔
                                ---
                                ## 关系事实
                                丢件触发保价赔付。
                                """);
    }

    private void reply(String text) {
        when(agent.call(anyList(), any(RuntimeContext.class)))
                .thenReturn(Mono.just(new AssistantMessage(text)));
    }

    @Test
    void parsesJsonFromCodeFence() {
        reply(
                """
                ```json
                {
                  "entities": [
                    {"name": "丢件", "type": "事件", "aliases": []},
                    {"name": "保价赔付", "type": "动作", "aliases": []}
                  ],
                  "relations": [
                    {"source": "丢件", "relation": "触发", "target": "保价赔付",
                     "evidence": "丢件触发保价赔付。",
                     "sourceRef": "knowledge/claim.md#关系事实"}
                  ]
                }
                ```
                """);

        ExtractionResult result = extractor.extract(document);

        assertThat(result.entities()).extracting(ExtractedEntity::name)
                .containsExactly("丢件", "保价赔付");
        assertThat(result.relations()).hasSize(1);
        ExtractedRelation relation = result.relations().get(0);
        assertThat(relation.source()).isEqualTo("丢件");
        assertThat(relation.relation()).isEqualTo("触发");
        assertThat(relation.target()).isEqualTo("保价赔付");
        assertThat(relation.evidence()).isEqualTo("丢件触发保价赔付。");
        assertThat(relation.sourceRef()).isEqualTo("knowledge/claim.md#关系事实");
    }

    @Test
    void parsesJsonWrappedInProse() {
        reply(
                """
                这是抽取结果：
                {"entities":[{"name":"丢件","type":"事件","aliases":[]},
                             {"name":"保价赔付","type":"动作","aliases":[]}],
                 "relations":[{"source":"丢件","relation":"触发","target":"保价赔付",
                 "evidence":"丢件触发保价赔付。","sourceRef":"knowledge/claim.md#关系事实"}]}
                完成。
                """);

        assertThat(extractor.extract(document).relations()).hasSize(1);
    }

    @Test
    void invalidJsonThrowsExtractionException() {
        reply("这不是 JSON");

        assertThatThrownBy(() -> extractor.extract(document))
                .isInstanceOf(ExtractionException.class);
    }

    @Test
    void dropsRelationWithUnknownSourceRef() {
        reply(
                """
                {"entities":[{"name":"丢件","type":"事件","aliases":[]},
                             {"name":"保价赔付","type":"动作","aliases":[]}],
                 "relations":[{"source":"丢件","relation":"触发","target":"保价赔付",
                 "evidence":"丢件触发保价赔付。","sourceRef":"knowledge/other.md#x"}]}
                """);

        assertThat(extractor.extract(document).relations()).isEmpty();
    }

    @Test
    void dropsRelationWithUnknownEndpoint() {
        reply(
                """
                {"entities":[{"name":"丢件","type":"事件","aliases":[]}],
                 "relations":[{"source":"丢件","relation":"触发","target":"不存在",
                 "evidence":"丢件触发不存在。","sourceRef":"knowledge/claim.md#关系事实"}]}
                """);

        assertThat(extractor.extract(document).relations()).isEmpty();
    }

    @Test
    void dropsBlankEntities() {
        reply(
                """
                {"entities":[{"name":"  ", "type":"事件", "aliases":[]},
                             {"name":"丢件","type":"事件","aliases":[]}],
                 "relations":[]}
                """);

        assertThat(extractor.extract(document).entities()).hasSize(1);
    }
}
