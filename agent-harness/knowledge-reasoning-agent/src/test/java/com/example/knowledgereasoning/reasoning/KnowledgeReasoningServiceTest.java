package com.example.knowledgereasoning.reasoning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.knowledgereasoning.knowledge.model.KnowledgeChunk;
import com.example.knowledgereasoning.knowledge.prompt.RagPromptBuilder;
import com.example.knowledgereasoning.knowledge.retrieval.Bm25KeywordRetriever;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.harness.agent.HarnessAgent;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class KnowledgeReasoningServiceTest {

    private static final List<KnowledgeChunk> CHUNKS =
            List.of(
                    new KnowledgeChunk(
                            "price-guard#1",
                            "price-guard",
                            "保价与声明价值赔付规则",
                            "赔付标准",
                            "knowledge/price-guard.md#赔付标准",
                            List.of("保价", "赔付", "丢件", "声明价值"),
                            "保价快件发生丢件或全损时，按声明价值赔付，最高不超过声明价值本身。"),
                    new KnowledgeChunk(
                            "invoice#1",
                            "invoice",
                            "电子发票开具规则",
                            "抬头与税号",
                            "knowledge/invoice.md#抬头与税号",
                            List.of("发票", "抬头", "税号"),
                            "企业抬头必须填写完整企业名称和纳税人识别号。"));

    private HarnessAgent agent;
    private KnowledgeReasoningService service;

    @BeforeEach
    void setUp() {
        agent = mock(HarnessAgent.class);
        service =
                new KnowledgeReasoningService(
                        new Bm25KeywordRetriever(CHUNKS), new RagPromptBuilder(), agent);
    }

    @Test
    void askBuildsPromptAndReturnsCitations() {
        when(agent.call(anyList(), any(RuntimeContext.class)))
                .thenReturn(Mono.just(new AssistantMessage("丢件按声明价值赔付 [1]")));

        PreparedQuery prepared = service.prepare("s1", "u1", "保价丢件怎么赔", 3);
        KnowledgeAnswer answer = service.ask(prepared).block();

        assertThat(answer).isNotNull();
        assertThat(answer.answer()).isEqualTo("丢件按声明价值赔付 [1]");
        assertThat(answer.citations()).isNotEmpty();
        assertThat(answer.citations().get(0).source())
                .isEqualTo("knowledge/price-guard.md#赔付标准");
        assertThat(answer.retrieval().hits().get(0).chunk().docId())
                .isEqualTo("price-guard");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Msg>> messages = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<RuntimeContext> context = ArgumentCaptor.forClass(RuntimeContext.class);
        verify(agent).call(messages.capture(), context.capture());

        assertThat(messages.getValue()).hasSize(1);
        assertThat(messages.getValue().get(0).getTextContent())
                .contains("<retrieved_knowledge>")
                .contains("按声明价值赔付")
                .contains("用户问题：保价丢件怎么赔");
        assertThat(context.getValue().getSessionId()).isEqualTo("s1");
        assertThat(context.getValue().getUserId()).isEqualTo("u1");
    }

    @Test
    void noHitPromptExplainsMissingKnowledge() {
        when(agent.call(anyList(), any(RuntimeContext.class)))
                .thenReturn(Mono.just(new AssistantMessage("知识库中没有相关规定")));

        PreparedQuery prepared = service.prepare("s1", "u1", "今天天气怎么样", 3);

        assertThat(prepared.retrieval().hits()).isEmpty();
        assertThat(prepared.prompt().text()).contains("（未检索到相关知识）");
        assertThat(prepared.prompt().citations()).isEmpty();
        assertThat(service.ask(prepared).block().answer()).isEqualTo("知识库中没有相关规定");
    }

    @Test
    void streamForwardsAgentEvents() {
        AgentEvent event = new TextBlockDeltaEvent("reply-1", "block-1", "你好");
        when(agent.streamEvents(anyList(), any(RuntimeContext.class)))
                .thenReturn(Flux.just(event));

        PreparedQuery prepared = service.prepare("s1", "u1", "保价丢件怎么赔", 3);

        StepVerifier.create(service.stream(prepared)).expectNext(event).verifyComplete();
    }

    @Test
    void retrieveReturnsTopK() {
        assertThat(service.retrieve("保价丢件", 1).hits()).hasSize(1);
        assertThat(service.retrieve("保价丢件", 1).hits().get(0).chunk().docId())
                .isEqualTo("price-guard");
    }

    @Test
    void prepareRejectsBlankQuestion() {
        assertThatThrownBy(() -> service.prepare("s1", "u1", "  ", 3))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("question");
    }
}
