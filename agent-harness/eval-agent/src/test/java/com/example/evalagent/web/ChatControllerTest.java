package com.example.evalagent.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

/**
 * POST /api/chat 契约(形态对齐 skill-agent ChatController):
 * {sessionId?, message} -> {sessionId, answer}; 校验失败 400。
 */
class ChatControllerTest {

    private ReActAgent agent;
    private WebTestClient client;

    @BeforeEach
    void setUp() {
        agent = mock(ReActAgent.class);
        client = WebTestClient.bindToController(new ChatController(agent)).build();
    }

    private Msg msgWithText(String text) {
        Msg msg = mock(Msg.class);
        when(msg.getTextContent()).thenReturn(text);
        return msg;
    }

    @Test
    void askReturnsAnswerAndSessionId() {
        Msg reply = msgWithText("已在运输中");
        when(agent.call(eq("客户C001的订单到哪了"), any(RuntimeContext.class)))
                .thenReturn(Mono.just(reply));

        client.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"sessionId\":\"demo-1\",\"message\":\"客户C001的订单到哪了\"}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.sessionId")
                .isEqualTo("demo-1")
                .jsonPath("$.answer")
                .isEqualTo("已在运输中");
    }

    @Test
    void askPropagatesSessionIdIntoRuntimeContext() {
        Msg reply = msgWithText("ok");
        when(agent.call(eq("hi"), any(RuntimeContext.class))).thenReturn(Mono.just(reply));

        client.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"sessionId\":\"sess-7\",\"message\":\"hi\"}")
                .exchange()
                .expectStatus()
                .isOk();

        ArgumentCaptor<RuntimeContext> captor = ArgumentCaptor.forClass(RuntimeContext.class);
        verify(agent).call(eq("hi"), captor.capture());
        // sessionId 必须进 RuntimeContext: span 归属(session 维度)靠它
        assertEquals("sess-7", captor.getValue().getSessionId());
    }

    @Test
    void missingSessionIdGetsGeneratedOne() {
        Msg reply = msgWithText("ok");
        when(agent.call(eq("hi"), any(RuntimeContext.class))).thenReturn(Mono.just(reply));

        client.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"message\":\"hi\"}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.sessionId")
                .value((Object v) -> assertNotNull(v));
    }

    @Test
    void blankMessageIsRejected() {
        client.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"message\":\"  \"}")
                .exchange()
                .expectStatus()
                .isBadRequest();
    }

    @Test
    void invalidSessionIdIsRejected() {
        client.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"sessionId\":\"bad id!!\",\"message\":\"hi\"}")
                .exchange()
                .expectStatus()
                .isBadRequest();
    }
}
