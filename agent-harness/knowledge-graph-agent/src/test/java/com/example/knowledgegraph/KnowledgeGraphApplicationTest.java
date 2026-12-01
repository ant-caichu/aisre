package com.example.knowledgegraph;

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
class KnowledgeGraphApplicationTest {

    private static final Path TMP = createTempDir();

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("knowledge-graph-test");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("agentscope.dashscope.api-key", () -> "test-key");
        registry.add("knowledge-graph.extraction-mode", () -> "rule");
        registry.add(
                "knowledge-graph.graph-cache-file",
                () -> TMP.resolve("graph.json").toString());
        registry.add(
                "knowledge-graph.workspace-dir",
                () -> TMP.resolve("workspace").toString());
        registry.add(
                "knowledge-graph.state-dir", () -> TMP.resolve("state").toString());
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
    void servesGraphPage() {
        web.get()
                .uri("/")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .value(
                        body ->
                                assertThat(body)
                                        .contains("知识图谱")
                                        .contains("/api/chat/stream")
                                        .contains("graph"));
    }

    @Test
    void graphIsBuiltOfflineFromRuleExtraction() {
        web.get()
                .uri("/api/graph")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.stats.entityCount")
                .value(count -> assertThat((Integer) count).isGreaterThan(0))
                .jsonPath("$.stats.relationCount")
                .value(count -> assertThat((Integer) count).isGreaterThan(0))
                .jsonPath("$.graph.nodes.length()")
                .value(count -> assertThat((Integer) count).isGreaterThan(0));
    }

    @Test
    void graphQueryLinksEntitiesAndReturnsEdges() {
        web.get()
                .uri(
                        uriBuilder ->
                                uriBuilder
                                        .path("/api/graph/query")
                                        .queryParam("q", "保价丢件")
                                        .queryParam("maxHops", 2)
                                        .build())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.seedIds.length()")
                .value(count -> assertThat((Integer) count).isGreaterThan(0))
                .jsonPath("$.edges.length()")
                .value(count -> assertThat((Integer) count).isGreaterThan(0));
    }
}
