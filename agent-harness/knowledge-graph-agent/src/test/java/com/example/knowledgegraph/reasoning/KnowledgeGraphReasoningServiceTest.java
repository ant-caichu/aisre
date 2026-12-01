package com.example.knowledgegraph.reasoning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.knowledgegraph.graph.extract.ExtractedEntity;
import com.example.knowledgegraph.graph.extract.ExtractedRelation;
import com.example.knowledgegraph.graph.model.KnowledgeGraph;
import com.example.knowledgegraph.graph.prompt.GraphPromptBuilder;
import com.example.knowledgegraph.graph.query.EntityLinker;
import com.example.knowledgegraph.graph.query.GraphQueryService;
import com.example.knowledgegraph.graph.store.GraphBuilder;
import com.example.knowledgegraph.graph.store.GraphStore;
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

class KnowledgeGraphReasoningServiceTest {

    private HarnessAgent agent;
    private KnowledgeGraphReasoningService service;

    @BeforeEach
    void setUp() {
        KnowledgeGraph graph =
                new GraphBuilder()
                        .build(
                                List.of(
                                        new ExtractedEntity(
                                                "保价服务", "服务", List.of("保价")),
                                        new ExtractedEntity(
                                                "高价值订单", "对象", List.of())),
                                List.of(
                                        new ExtractedRelation(
                                                "保价服务",
                                                "适用于",
                                                "高价值订单",
                                                "保价服务适用于高价值订单。",
                                                "knowledge/claim.md#s")));
        GraphStore store = new GraphStore(graph);
        EntityLinker linker = new EntityLinker(store);
        GraphQueryService queryService = new GraphQueryService(store, linker);
        agent = mock(HarnessAgent.class);
        service =
                new KnowledgeGraphReasoningService(
                        queryService, new GraphPromptBuilder(), agent, 3, 30, 60, 10);
    }

    @Test
    void prepareBuildsGraphPromptAndContext() {
        PreparedGraphQuery prepared = service.prepare("s1", "u1", "保价服务", 1);

        assertThat(prepared.graph().seeds()).isNotEmpty();
        assertThat(prepared.prompt().text())
                .contains("<knowledge_graph>")
                .contains("[1] 保价服务 --适用于--> 高价值订单");
        assertThat(prepared.context().getSessionId()).isEqualTo("s1");
        assertThat(prepared.context().getUserId()).isEqualTo("u1");
    }

    @Test
    void askReturnsAnswerAndCitations() {
        when(agent.call(anyList(), any(RuntimeContext.class)))
                .thenReturn(Mono.just(new AssistantMessage("答案 [1]")));
        PreparedGraphQuery prepared = service.prepare("s1", "u1", "保价服务", 1);

        GraphAnswer answer = service.ask(prepared).block();

        assertThat(answer).isNotNull();
        assertThat(answer.answer()).isEqualTo("答案 [1]");
        assertThat(answer.citations()).hasSize(1);
        assertThat(answer.citations().get(0).subject()).isEqualTo("保价服务");
        assertThat(answer.graph().edges()).hasSize(1);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Msg>> messages = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<RuntimeContext> context = ArgumentCaptor.forClass(RuntimeContext.class);
        verify(agent).call(messages.capture(), context.capture());
        assertThat(messages.getValue()).hasSize(1);
        assertThat(messages.getValue().get(0).getTextContent())
                .contains("<knowledge_graph>")
                .contains("用户问题：保价服务");
        assertThat(context.getValue().getSessionId()).isEqualTo("s1");
        assertThat(context.getValue().getUserId()).isEqualTo("u1");
    }

    @Test
    void noMatchStillProducesPromptAndAnswer() {
        when(agent.call(anyList(), any(RuntimeContext.class)))
                .thenReturn(Mono.just(new AssistantMessage("知识图谱中没有相关规定")));
        PreparedGraphQuery prepared = service.prepare("s1", "u1", "今天天气", 1);

        assertThat(prepared.graph().seeds()).isEmpty();
        assertThat(prepared.prompt().text()).contains("（未匹配到知识图谱实体）");
        assertThat(prepared.prompt().citations()).isEmpty();
        assertThat(service.ask(prepared).block().answer())
                .isEqualTo("知识图谱中没有相关规定");
    }

    @Test
    void streamForwardsAgentEvents() {
        AgentEvent event = new TextBlockDeltaEvent("reply", "block", "你好");
        when(agent.streamEvents(anyList(), any(RuntimeContext.class)))
                .thenReturn(Flux.just(event));
        PreparedGraphQuery prepared = service.prepare("s1", "u1", "保价服务", 1);

        StepVerifier.create(service.stream(prepared)).expectNext(event).verifyComplete();
    }

    @Test
    void prepareRejectsBlankQuestion() {
        assertThatThrownBy(() -> service.prepare("s1", "u1", "  ", 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("question");
    }

    @Test
    void prepareRejectsBlankSessionOrUser() {
        assertThatThrownBy(() -> service.prepare(" ", "u1", "保价服务", 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sessionId");
        assertThatThrownBy(() -> service.prepare("s1", " ", "保价服务", 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("userId");
    }
}
