package com.example.knowledgegraph.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.knowledgegraph.config.KnowledgeGraphProperties;
import com.example.knowledgegraph.graph.extract.ExtractedEntity;
import com.example.knowledgegraph.graph.extract.ExtractedRelation;
import com.example.knowledgegraph.graph.model.Entity;
import com.example.knowledgegraph.graph.model.EntityMatch;
import com.example.knowledgegraph.graph.model.GraphQueryResult;
import com.example.knowledgegraph.graph.model.KnowledgeGraph;
import com.example.knowledgegraph.graph.prompt.GraphCitation;
import com.example.knowledgegraph.graph.prompt.GraphPrompt;
import com.example.knowledgegraph.graph.store.GraphBuilder;
import com.example.knowledgegraph.graph.store.GraphStore;
import com.example.knowledgegraph.reasoning.GraphAnswer;
import com.example.knowledgegraph.reasoning.KnowledgeGraphReasoningService;
import com.example.knowledgegraph.reasoning.PreparedGraphQuery;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.TextBlockDeltaEvent;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class ChatControllerTest {

    private KnowledgeGraphReasoningService service;
    private GraphStore store;
    private WebTestClient client;

    private static KnowledgeGraphProperties properties() {
        return new KnowledgeGraphProperties(
                "classpath*:knowledge/*.md",
                "rule",
                "./graph.json",
                2,
                3,
                30,
                60,
                10,
                60,
                "./ws",
                "./state",
                6,
                "sys");
    }

    @BeforeEach
    void setUp() {
        service = mock(KnowledgeGraphReasoningService.class);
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
        store = new GraphStore(graph);
        client =
                WebTestClient.bindToController(
                                new ChatController(
                                        service, properties(), new ObjectMapper(), store))
                        .build();
    }

    private PreparedGraphQuery prepared() {
        Entity subject = store.current().entity("保价服务");
        GraphQueryResult result =
                new GraphQueryResult(
                        List.of(new EntityMatch(subject, "保价", "alias")),
                        List.of(subject),
                        List.of(),
                        List.of(),
                        false,
                        0);
        GraphPrompt prompt =
                new GraphPrompt(
                        "<knowledge_graph>保价服务 --适用于--> 高价值订单</knowledge_graph>",
                        List.of(
                                new GraphCitation(
                                        1,
                                        "保价服务",
                                        "适用于",
                                        "高价值订单",
                                        "保价服务适用于高价值订单。",
                                        "knowledge/claim.md#s")));
        RuntimeContext context =
                RuntimeContext.builder().sessionId("s1").userId("u1").build();
        return new PreparedGraphQuery(result, prompt, context);
    }

    @Test
    void askReturnsAnswerCitationsAndGraph() {
        PreparedGraphQuery prepared = prepared();
        when(service.prepare(eq("s1"), eq("u1"), eq("保价服务"), eq(2)))
                .thenReturn(prepared);
        when(service.ask(any(PreparedGraphQuery.class)))
                .thenReturn(
                        Mono.just(
                                new GraphAnswer(
                                        "答案 [1]",
                                        prepared.prompt().citations(),
                                        prepared.graph())));

        client.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(
                        "{\"sessionId\":\"s1\",\"userId\":\"u1\",\"message\":\"保价服务\"}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.sessionId")
                .isEqualTo("s1")
                .jsonPath("$.answer")
                .isEqualTo("答案 [1]")
                .jsonPath("$.citations[0].subject")
                .isEqualTo("保价服务")
                .jsonPath("$.graph.seedIds[0]")
                .isEqualTo("保价服务")
                .jsonPath("$.graph.nodes[0].name")
                .isEqualTo("保价服务")
                .jsonPath("$.graph.nodes[0].degree")
                .isEqualTo(1);
    }

    @Test
    void askGeneratesSessionAndDefaultsUserAndHops() {
        PreparedGraphQuery prepared = prepared();
        when(service.prepare(anyString(), eq("demo-user"), eq("你好"), eq(2)))
                .thenReturn(prepared);
        when(service.ask(any(PreparedGraphQuery.class)))
                .thenReturn(
                        Mono.just(
                                new GraphAnswer(
                                        "回答", List.of(), prepared.graph())));

        client.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"message\":\"你好\"}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.sessionId")
                .isNotEmpty()
                .jsonPath("$.answer")
                .isEqualTo("回答");
    }

    @Test
    void askUsesRequestedMaxHops() {
        PreparedGraphQuery prepared = prepared();
        when(service.prepare(eq("s1"), eq("u1"), eq("保价服务"), eq(1)))
                .thenReturn(prepared);
        when(service.ask(any(PreparedGraphQuery.class)))
                .thenReturn(
                        Mono.just(
                                new GraphAnswer(
                                        "回答", List.of(), prepared.graph())));

        client.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(
                        "{\"sessionId\":\"s1\",\"userId\":\"u1\",\"message\":\"保价服务\",\"maxHops\":1}")
                .exchange()
                .expectStatus()
                .isOk();
    }

    @Test
    void rejectsBlankMessage() {
        client.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"message\":\"  \"}")
                .exchange()
                .expectStatus()
                .isBadRequest();
    }

    @Test
    void rejectsInvalidSessionId() {
        client.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"sessionId\":\"bad id!\",\"message\":\"hi\"}")
                .exchange()
                .expectStatus()
                .isBadRequest();
    }

    @Test
    void streamStartsWithGraphThenAgentEvents() {
        PreparedGraphQuery prepared = prepared();
        when(service.prepare(eq("s1"), eq("u1"), eq("保价服务"), eq(2)))
                .thenReturn(prepared);
        when(service.stream(any(PreparedGraphQuery.class)))
                .thenReturn(Flux.just(new TextBlockDeltaEvent("r", "b", "你好呀")));

        client.post()
                .uri("/api/chat/stream")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(
                        "{\"sessionId\":\"s1\",\"userId\":\"u1\",\"message\":\"保价服务\"}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .value(
                        body ->
                                assertThat(body)
                                        .contains("event:graph")
                                        .contains("event:answer")
                                        .contains("你好呀"));
    }
}
