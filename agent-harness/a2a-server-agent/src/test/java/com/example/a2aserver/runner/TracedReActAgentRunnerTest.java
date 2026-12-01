package com.example.a2aserver.runner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.a2aserver.config.OrderAgentProperties;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.a2a.server.executor.runner.AgentRequestOptions;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class TracedReActAgentRunnerTest {

    private static final String REMOTE_TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String REMOTE_SPAN_ID = "00f067aa0ba902b7";

    @Test
    void serverSpanIsChildOfRemoteClientSpan() {
        InMemorySpanExporter exporter = InMemorySpanExporter.create();
        SdkTracerProvider provider =
                SdkTracerProvider.builder()
                        .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                        .build();
        try {
            Tracer tracer = provider.get("test");
            ReActAgent agent = mock(ReActAgent.class);
            when(agent.streamEvents(anyList())).thenReturn(Flux.empty());

            OrderAgentProperties props =
                    new OrderAgentProperties("order-specialist", "desc", 5, "sys");
            TracedReActAgentRunner runner =
                    new TracedReActAgentRunner(() -> agent, tracer, props);

            Msg request =
                    Msg.builder()
                            .id("m1")
                            .role(MsgRole.USER)
                            .textContent("订单到哪了")
                            .metadata(
                                    Map.of(
                                            "traceparent",
                                            "00-"
                                                    + REMOTE_TRACE_ID
                                                    + "-"
                                                    + REMOTE_SPAN_ID
                                                    + "-01"))
                            .build();
            AgentRequestOptions options = new AgentRequestOptions();
            options.setTaskId("task-1");

            runner.streamEvents(List.of(request), options).blockLast();

            SpanData serverSpan =
                    exporter.getFinishedSpanItems().stream()
                            .filter(s -> s.getName().startsWith("a2a.server.handle"))
                            .findFirst()
                            .orElseThrow();

            assertThat(serverSpan.getKind()).isEqualTo(SpanKind.SERVER);
            assertThat(serverSpan.getTraceId()).isEqualTo(REMOTE_TRACE_ID);
            assertThat(serverSpan.getParentSpanId()).isEqualTo(REMOTE_SPAN_ID);
        } finally {
            provider.close();
        }
    }
}
