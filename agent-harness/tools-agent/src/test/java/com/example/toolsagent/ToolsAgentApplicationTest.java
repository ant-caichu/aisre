package com.example.toolsagent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.core.env.Environment;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ToolsAgentApplicationTest {

    private static final Path TMP = createTempDir();

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("tools-agent-test");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("agentscope.dashscope.api-key", () -> "test-key");
        registry.add("tools-agent.mcp.server-port", () -> 0);
        registry.add("tools-agent.state-dir", () -> TMP.resolve("state").toString());
        registry.add("tools-agent.order-store-file", () -> TMP.resolve("orders.json").toString());
        registry.add("tools-agent.export-dir", () -> TMP.resolve("exports").toString());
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
        assertEquals("127.0.0.1", environment.getProperty("server.address"));
    }

    @Test
    void pageAndPolicyApiWorkWithoutModelCall() {
        web.get()
                .uri("/")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .value(body -> assertTrue(body.contains("权限实验室")));

        web.get()
                .uri("/api/policy?sessionId=smoke")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.tools.length()")
                .isEqualTo(6);

        web.post()
                .uri("/api/policy/check")
                .bodyValue(
                        Map.of(
                                "sessionId", "smoke",
                                "toolName", "delete_order",
                                "input", Map.of()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.behavior")
                .isEqualTo("DENY");
    }
}
