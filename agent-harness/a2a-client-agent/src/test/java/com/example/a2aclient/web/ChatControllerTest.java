package com.example.a2aclient.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.a2aclient.config.A2aClientProperties;
import com.example.a2aclient.service.A2aClientService;
import com.example.a2aclient.service.ChatResult;
import io.a2a.spec.AgentCard;
import io.agentscope.core.a2a.agent.card.AgentCardResolver;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

class ChatControllerTest {

    private final A2aClientService service = mock(A2aClientService.class);
    private final AgentCardResolver resolver = mock(AgentCardResolver.class);
    private final A2aClientProperties props =
            new A2aClientProperties(
                    "http://127.0.0.1:8886",
                    "/.well-known/agent-card.json",
                    "order-specialist",
                    120,
                    A2aClientProperties.DiscoveryMode.NACOS,
                    new A2aClientProperties.Nacos("127.0.0.1:8848", "public", "nacos", ""));
    private final WebTestClient client =
            WebTestClient.bindToController(new ChatController(service, resolver, props))
                    .controllerAdvice(new ApiExceptionHandler())
                    .build();

    @Test
    void resolvesCardByConfiguredAgentName() {
        AgentCard card = mock(AgentCard.class);
        when(resolver.getAgentCard("order-specialist")).thenReturn(card);

        ChatController controller = new ChatController(service, resolver, props);

        assertThat(controller.remoteCard().block()).isSameAs(card);
        verify(resolver).getAgentCard("order-specialist");
    }

    @Test
    void returnsAnswerAndTraceId() {
        when(service.ask("订单到哪了")).thenReturn(Mono.just(new ChatResult("已发货", "trace-1", 12)));

        client.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"message\":\"订单到哪了\"}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.answer")
                .isEqualTo("已发货")
                .jsonPath("$.traceId")
                .isEqualTo("trace-1");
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
    void mapsTimeoutToGatewayTimeout() {
        when(service.ask(anyString())).thenReturn(Mono.error(new TimeoutException("too slow")));

        client.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"message\":\"hi\"}")
                .exchange()
                .expectStatus()
                .isEqualTo(504);
    }

    @Test
    void mapsRemoteFailureToBadGateway() {
        when(service.ask(anyString())).thenReturn(Mono.error(new IllegalStateException("remote down")));

        client.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"message\":\"hi\"}")
                .exchange()
                .expectStatus()
                .isEqualTo(502)
                .expectBody()
                .jsonPath("$.message")
                .value(message -> org.assertj.core.api.Assertions.assertThat(message.toString())
                        .contains("remote agent call failed"));
    }
}
