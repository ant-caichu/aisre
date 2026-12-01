package com.example.knowledgereasoning.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.knowledgereasoning.knowledge.prompt.Citation;
import com.example.knowledgereasoning.web.dto.HitView;
import com.example.knowledgereasoning.web.dto.RetrievalView;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.event.AgentEndEvent;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentEventType;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.ToolResultState;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.codec.ServerSentEvent;

class AgentEventSseMapperTest {

    private final ObjectMapper json = new ObjectMapper();
    private final List<Citation> citations =
            List.of(
                    new Citation(
                            1, "knowledge/price-guard.md#赔付标准", "保价规则", "赔付标准"));
    private final AgentEventSseMapper mapper =
            new AgentEventSseMapper(json, "s1", citations);

    @Test
    void mapsTextDeltaToAnswer() {
        ServerSentEvent<String> sse =
                mapper.map(new TextBlockDeltaEvent("r", "b", "你好")).blockFirst();

        assertThat(sse).isNotNull();
        assertThat(sse.event()).isEqualTo("answer");
        assertThat(sse.data()).contains("\"delta\":\"你好\"");
    }

    @Test
    void mapsThinkingDeltaToThought() {
        ServerSentEvent<String> sse =
                mapper.map(new ThinkingBlockDeltaEvent("r", "b", "先看规则")).blockFirst();

        assertThat(sse).isNotNull();
        assertThat(sse.event()).isEqualTo("thought");
        assertThat(sse.data()).contains("先看规则");
    }

    @Test
    void mapsToolCallToAction() {
        ServerSentEvent<String> sse =
                mapper.map(new ToolCallStartEvent("r", "call-1", "memory_search"))
                        .blockFirst();

        assertThat(sse).isNotNull();
        assertThat(sse.event()).isEqualTo("action");
        assertThat(sse.data()).contains("memory_search");
    }

    @Test
    void mapsToolResultToObservation() {
        ServerSentEvent<String> sse =
                mapper.map(
                                new ToolResultEndEvent(
                                        "r", "call-1", "memory_search", ToolResultState.SUCCESS))
                        .blockFirst();

        assertThat(sse).isNotNull();
        assertThat(sse.event()).isEqualTo("observation");
        assertThat(sse.data()).contains("memory_search").contains("SUCCESS");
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
                .contains("knowledge/price-guard.md#赔付标准");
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

    @Test
    void retrievalEventCarriesHits() {
        RetrievalView retrieval =
                new RetrievalView(
                        "保价丢件",
                        1,
                        List.of(
                                new HitView(
                                        1,
                                        "price-guard#1",
                                        "price-guard",
                                        "保价规则",
                                        "赔付标准",
                                        "knowledge/price-guard.md#赔付标准",
                                        3.42,
                                        List.of("保价", "丢件"),
                                        "预览")));

        ServerSentEvent<String> sse = mapper.retrievalEvent(retrieval);

        assertThat(sse.event()).isEqualTo("retrieval");
        assertThat(sse.data())
                .contains("\"query\":\"保价丢件\"")
                .contains("price-guard#1")
                .contains("3.42");
    }
}
