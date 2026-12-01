package com.example.knowledgegraph.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.knowledgegraph.graph.prompt.GraphCitation;
import com.example.knowledgegraph.web.dto.GraphEdgeView;
import com.example.knowledgegraph.web.dto.GraphNodeView;
import com.example.knowledgegraph.web.dto.GraphPathView;
import com.example.knowledgegraph.web.dto.GraphView;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.event.AgentEndEvent;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentEventType;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.message.AssistantMessage;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.codec.ServerSentEvent;

class AgentEventSseMapperTest {

    private final ObjectMapper json = new ObjectMapper();
    private final List<GraphCitation> citations =
            List.of(
                    new GraphCitation(
                            1,
                            "保价服务",
                            "适用于",
                            "高价值订单",
                            "保价服务适用于高价值订单。",
                            "knowledge/claim.md#s"));
    private final AgentEventSseMapper mapper =
            new AgentEventSseMapper(json, "s1", citations);

    private static GraphView view() {
        return new GraphView(
                List.of("保价服务"),
                List.of(
                        new GraphNodeView(
                                "保价服务", "保价服务", "服务", List.of("保价"), 1, true)),
                List.of(
                        new GraphEdgeView(
                                "rel-1",
                                "保价服务",
                                "适用于",
                                "高价值订单",
                                "保价服务适用于高价值订单。",
                                "knowledge/claim.md#s")),
                List.of(
                        new GraphPathView(
                                List.of("保价服务", "高价值订单"), List.of("rel-1"))),
                false,
                1);
    }

    @Test
    void mapsGraphEvent() {
        ServerSentEvent<String> sse = mapper.graphEvent(view());

        assertThat(sse.event()).isEqualTo("graph");
        assertThat(sse.data())
                .contains("\"seedIds\":[\"保价服务\"]")
                .contains("rel-1");
    }

    @Test
    void mapsTextDeltaToAnswer() {
        ServerSentEvent<String> sse =
                mapper.map(new TextBlockDeltaEvent("r", "b", "你好")).blockFirst();

        assertThat(sse).isNotNull();
        assertThat(sse.event()).isEqualTo("answer");
        assertThat(sse.data()).contains("\"delta\":\"你好\"");
    }

    @Test
    void mapsAgentResultWithCitations() {
        ServerSentEvent<String> sse =
                mapper.map(new AgentResultEvent(new AssistantMessage("答案 [1]")))
                        .blockFirst();

        assertThat(sse).isNotNull();
        assertThat(sse.event()).isEqualTo("result");
        assertThat(sse.data())
                .contains("\"answer\":\"答案 [1]\"")
                .contains("knowledge/claim.md#s");
    }

    @Test
    void mapsAgentEndToDone() {
        ServerSentEvent<String> sse = mapper.map(new AgentEndEvent("r")).blockFirst();

        assertThat(sse).isNotNull();
        assertThat(sse.event()).isEqualTo("done");
    }

    @Test
    void ignoresUnhandledEvents() {
        AgentEvent event = mock(AgentEvent.class);
        when(event.getType()).thenReturn(AgentEventType.MODEL_CALL_START);

        assertThat(mapper.map(event).collectList().block()).isEmpty();
    }

    @Test
    void errorEventDoesNotLeakExceptionMessage() {
        ServerSentEvent<String> sse =
                mapper.errorEvent(new RuntimeException("sk-secret-key"));

        assertThat(sse.event()).isEqualTo("error");
        assertThat(sse.data())
                .contains("RuntimeException")
                .doesNotContain("sk-secret-key");
    }
}
