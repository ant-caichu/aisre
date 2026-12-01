package com.example.knowledgereasoning.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.knowledgereasoning.config.KnowledgeReasoningProperties;
import com.example.knowledgereasoning.knowledge.model.KnowledgeChunk;
import com.example.knowledgereasoning.knowledge.model.RetrievalHit;
import com.example.knowledgereasoning.reasoning.KnowledgeReasoningService;
import com.example.knowledgereasoning.reasoning.RetrievalResult;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

class KnowledgeControllerTest {

    private static final KnowledgeChunk PRICE_GUARD_1 =
            new KnowledgeChunk(
                    "price-guard#1",
                    "price-guard",
                    "保价与声明价值赔付规则",
                    "适用场景",
                    "knowledge/price-guard.md#适用场景",
                    List.of("保价", "赔付", "丢件"),
                    "保价服务适用于声明价值超过 1000 元的订单。");

    private static final KnowledgeChunk PRICE_GUARD_2 =
            new KnowledgeChunk(
                    "price-guard#2",
                    "price-guard",
                    "保价与声明价值赔付规则",
                    "赔付标准",
                    "knowledge/price-guard.md#赔付标准",
                    List.of("保价", "赔付", "丢件"),
                    "保价快件发生丢件或全损时，按声明价值赔付。");

    private static final KnowledgeChunk INVOICE_1 =
            new KnowledgeChunk(
                    "invoice#1",
                    "invoice",
                    "电子发票开具规则",
                    "抬头与税号",
                    "knowledge/invoice.md#抬头与税号",
                    List.of("发票", "抬头", "税号"),
                    "企业抬头必须填写完整企业名称和纳税人识别号。");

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
                                new KnowledgeController(
                                        service,
                                        List.of(PRICE_GUARD_1, PRICE_GUARD_2, INVOICE_1),
                                        properties))
                        .build();
    }

    @Test
    void knowledgeGroupsChunksByDocument() {
        client.get()
                .uri("/api/knowledge")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.chunkCount")
                .isEqualTo(3)
                .jsonPath("$.documents.length()")
                .isEqualTo(2)
                .jsonPath("$.documents[0].docId")
                .isEqualTo("price-guard")
                .jsonPath("$.documents[0].title")
                .isEqualTo("保价与声明价值赔付规则")
                .jsonPath("$.documents[0].keywords[0]")
                .isEqualTo("保价")
                .jsonPath("$.documents[0].sections.length()")
                .isEqualTo(2)
                .jsonPath("$.documents[0].sections[1].source")
                .isEqualTo("knowledge/price-guard.md#赔付标准");
    }

    @Test
    void retrieveReturnsScoreAndMatchedTerms() {
        when(service.retrieve("保价丢件", 1))
                .thenReturn(
                        new RetrievalResult(
                                "保价丢件",
                                1,
                                List.of(
                                        new RetrievalHit(
                                                PRICE_GUARD_2,
                                                3.42,
                                                List.of("保价", "丢件")))));

        client.get()
                .uri(
                        uriBuilder ->
                                uriBuilder
                                        .path("/api/retrieve")
                                        .queryParam("q", "保价丢件")
                                        .queryParam("topK", 1)
                                        .build())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.query")
                .isEqualTo("保价丢件")
                .jsonPath("$.topK")
                .isEqualTo(1)
                .jsonPath("$.hits[0].rank")
                .isEqualTo(1)
                .jsonPath("$.hits[0].docId")
                .isEqualTo("price-guard")
                .jsonPath("$.hits[0].score")
                .isEqualTo(3.42)
                .jsonPath("$.hits[0].matchedTerms[1]")
                .isEqualTo("丢件")
                .jsonPath("$.hits[0].preview")
                .value(preview -> assertThat((String) preview).isNotBlank());
    }

    @Test
    void retrieveUsesConfiguredTopKWhenAbsent() {
        when(service.retrieve("保价", 3))
                .thenReturn(new RetrievalResult("保价", 3, List.of()));

        client.get()
                .uri(uriBuilder -> uriBuilder.path("/api/retrieve").queryParam("q", "保价").build())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.topK")
                .isEqualTo(3);
    }

    @Test
    void retrieveRejectsBlankQuery() {
        client.get()
                .uri(uriBuilder -> uriBuilder.path("/api/retrieve").queryParam("q", "  ").build())
                .exchange()
                .expectStatus()
                .isBadRequest();
    }
}
