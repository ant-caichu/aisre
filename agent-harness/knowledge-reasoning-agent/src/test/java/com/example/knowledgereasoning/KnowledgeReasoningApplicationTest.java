package com.example.knowledgereasoning;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class KnowledgeReasoningApplicationTest {

    private static final Path TMP = createTempDir();

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("knowledge-reasoning-test");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("agentscope.dashscope.api-key", () -> "test-key");
        registry.add(
                "knowledge-reasoning.workspace-dir",
                () -> TMP.resolve("workspace").toString());
        registry.add(
                "knowledge-reasoning.state-dir", () -> TMP.resolve("state").toString());
    }

    @LocalServerPort int port;

    @Autowired Environment environment;

    private WebTestClient web;

    @BeforeEach
    void setUp() {
        web = WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + port).build();
    }

    @Test
    void bindsLoopbackOnly() {
        assertThat(environment.getProperty("server.address")).isEqualTo("127.0.0.1");
    }

    @Test
    void servesChatPage() {
        web.get()
                .uri("/")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .value(
                        body ->
                                assertThat(body)
                                        .contains("知识推理")
                                        .contains("/api/chat/stream")
                                        .contains("retrieval"));
    }

    @Test
    void knowledgeAndRetrievalWorkWithoutModelCall() {
        web.get()
                .uri("/api/knowledge")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.documents.length()")
                .isEqualTo(5)
                .jsonPath("$.chunkCount")
                .value(count -> assertThat((Integer) count).isGreaterThanOrEqualTo(5));

        web.get()
                .uri(
                        uriBuilder ->
                                uriBuilder
                                        .path("/api/retrieve")
                                        .queryParam("q", "保价丢件")
                                        .queryParam("topK", 3)
                                        .build())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.hits[0].docId")
                .isEqualTo("price-guard")
                .jsonPath("$.hits[0].score")
                .exists();
    }
}
