package com.example.knowledgereasoning.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.knowledgereasoning.config.KnowledgeReasoningProperties;
import com.example.knowledgereasoning.knowledge.model.KnowledgeChunk;
import com.example.knowledgereasoning.knowledge.model.RetrievalHit;
import com.example.knowledgereasoning.knowledge.prompt.Citation;
import com.example.knowledgereasoning.knowledge.prompt.RagPrompt;
import com.example.knowledgereasoning.reasoning.KnowledgeAnswer;
import com.example.knowledgereasoning.reasoning.KnowledgeReasoningService;
import com.example.knowledgereasoning.reasoning.PreparedQuery;
import com.example.knowledgereasoning.reasoning.RetrievalResult;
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

    private KnowledgeReasoningService service;
    private WebTestClient client;

    @BeforeEach
    void setUp() {
        service = mock(KnowledgeReasoningService.class);
        KnowledgeReasoningProperties properties =
                new KnowledgeReasoningProperties(
                        "classpath*:knowledge/*.md", 3, 0.0, "./ws", "./state", 6, "sys");
        client =
                WebTestClient.bindToController(
                                new ChatController(service, properties, new ObjectMapper()))
                        .build();
    }

    private static PreparedQuery prepared(String sessionId, String userId) {
        KnowledgeChunk chunk =
                new KnowledgeChunk(
                        "price-guard#1",
                        "price-guard",
                        "保价与声明价值赔付规则",
                        "赔付标准",
                        "knowledge/price-guard.md#赔付标准",
                        List.of("保价", "赔付", "丢件"),
                        "保价快件发生丢件或全损时，按声明价值赔付。");
        RetrievalResult retrieval =
                new RetrievalResult(
                        "保价丢件怎么赔", 3, List.of(new RetrievalHit(chunk, 3.42, List.of("保价", "丢件"))));
        RagPrompt prompt =
                new RagPrompt(
                        "<retrieved_knowledge>...</retrieved_knowledge>",
                        List.of(
                                new Citation(
                                        1,
                                        "knowledge/price-guard.md#赔付标准",
                                        "保价与声明价值赔付规则",
                                        "赔付标准")));
        RuntimeContext context =
                RuntimeContext.builder().sessionId(sessionId).userId(userId).build();
        return new PreparedQuery(retrieval, prompt, context);
    }

    @Test
    void askReturnsAnswerCitationsAndRetrieval() {
        PreparedQuery prepared = prepared("s1", "u1");
        when(service.prepare(eq("s1"), eq("u1"), eq("保价丢件怎么赔"), eq(3)))
                .thenReturn(prepared);
        when(service.ask(any(PreparedQuery.class)))
                .thenReturn(
                        Mono.just(
                                new KnowledgeAnswer(
                                        "答案 [1]",
                                        prepared.prompt().citations(),
                                        prepared.retrieval())));

        client.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(
                        "{\"sessionId\":\"s1\",\"userId\":\"u1\","
                                + "\"message\":\"保价丢件怎么赔\",\"topK\":3}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.sessionId")
                .isEqualTo("s1")
                .jsonPath("$.answer")
                .isEqualTo("答案 [1]")
                .jsonPath("$.citations[0].source")
                .isEqualTo("knowledge/price-guard.md#赔付标准")
                .jsonPath("$.retrieval.query")
                .isEqualTo("保价丢件怎么赔")
                .jsonPath("$.retrieval.hits[0].docId")
                .isEqualTo("price-guard")
                .jsonPath("$.retrieval.hits[0].score")
                .isEqualTo(3.42)
                .jsonPath("$.retrieval.hits[0].matchedTerms[0]")
                .isEqualTo("保价");
    }

    @Test
    void askGeneratesSessionIdAndDefaultsUserId() {
        PreparedQuery prepared = prepared("generated", "demo-user");
        when(service.prepare(anyString(), eq("demo-user"), eq("你好"), eq(3)))
                .thenReturn(prepared);
        when(service.ask(any(PreparedQuery.class)))
                .thenReturn(
                        Mono.just(
                                new KnowledgeAnswer(
                                        "回答",
                                        List.of(),
                                        prepared.retrieval())));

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
    void streamStartsWithRetrievalThenAgentEvents() {
        PreparedQuery prepared = prepared("s1", "u1");
        when(service.prepare(eq("s1"), eq("u1"), eq("你好"), eq(3)))
                .thenReturn(prepared);
        when(service.stream(any(PreparedQuery.class)))
                .thenReturn(Flux.just(new TextBlockDeltaEvent("r", "b", "你好呀")));

        client.post()
                .uri("/api/chat/stream")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"sessionId\":\"s1\",\"userId\":\"u1\",\"message\":\"你好\"}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .value(
                        body ->
                                assertThat(body)
                                        .contains("event:retrieval")
                                        .contains("event:answer")
                                        .contains("你好呀"));
    }
}
