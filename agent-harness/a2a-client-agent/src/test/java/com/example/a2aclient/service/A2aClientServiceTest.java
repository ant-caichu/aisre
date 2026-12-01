package com.example.a2aclient.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.a2aclient.agent.RemoteAgent;
import com.example.a2aclient.agent.RemoteAgentFactory;
import com.example.a2aclient.config.A2aClientProperties;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class A2aClientServiceTest {

    @Test
    void injectsTraceparentAndReturnsAnswer() {
        InMemorySpanExporter exporter = InMemorySpanExporter.create();
        SdkTracerProvider provider =
                SdkTracerProvider.builder()
                        .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                        .build();
        try {
            Tracer tracer = provider.get("test");
            AtomicReference<List<Msg>> captured = new AtomicReference<>();
            RemoteAgentFactory factory =
                    () ->
                            (RemoteAgent)
                                    msgs -> {
                                        captured.set(msgs);
                                        return Mono.just(
                                                Msg.builder()
                                                        .id("r1")
                                                        .role(MsgRole.ASSISTANT)
                                                        .textContent("已发货, 正在派件")
                                                        .build());
                                    };
            A2aClientProperties props =
                    new A2aClientProperties(
                            "http://127.0.0.1:8886",
                            "/.well-known/agent-card.json",
                            "order-specialist",
                            120,
                            A2aClientProperties.DiscoveryMode.WELL_KNOWN,
                            new A2aClientProperties.Nacos(
                                    "127.0.0.1:8848", "public", "nacos", ""));
            A2aClientService service = new A2aClientService(factory, tracer, props);

            ChatResult result = service.ask("C001 的订单到哪了").block();

            assertThat(result).isNotNull();
            assertThat(result.answer()).isEqualTo("已发货, 正在派件");

            Msg sent = captured.get().get(0);
            assertThat(sent.getRole()).isEqualTo(MsgRole.USER);
            assertThat(sent.getTextContent()).isEqualTo("C001 的订单到哪了");
            String traceparent = String.valueOf(sent.getMetadata().get("traceparent"));
            assertThat(traceparent).startsWith("00-");

            SpanData sendSpan =
                    exporter.getFinishedSpanItems().stream()
                            .filter(s -> s.getName().startsWith("a2a.send"))
                            .findFirst()
                            .orElseThrow();
            SpanData rootSpan =
                    exporter.getFinishedSpanItems().stream()
                            .filter(s -> s.getName().equals("a2a.request"))
                            .findFirst()
                            .orElseThrow();

            assertThat(sendSpan.getKind()).isEqualTo(SpanKind.CLIENT);
            assertThat(sendSpan.getParentSpanId()).isEqualTo(rootSpan.getSpanId());
            assertThat(traceparent).contains(sendSpan.getTraceId());
            assertThat(result.traceId()).isEqualTo(sendSpan.getTraceId());
        } finally {
            provider.close();
        }
    }

    @Test
    void failedRemoteTaskBecomesError() {
        SdkTracerProvider provider = SdkTracerProvider.builder().build();
        try {
            Tracer tracer = provider.get("test");
            RemoteAgentFactory factory =
                    () ->
                            msgs ->
                                    Mono.just(
                                            Msg.builder()
                                                    .id("r1")
                                                    .role(MsgRole.ASSISTANT)
                                                    .textContent(
                                                            "A2A task ended with state: FAILED, message: boom")
                                                    .build());
            A2aClientProperties props =
                    new A2aClientProperties(
                            "http://127.0.0.1:8886",
                            "/.well-known/agent-card.json",
                            "order-specialist",
                            120,
                            A2aClientProperties.DiscoveryMode.WELL_KNOWN,
                            new A2aClientProperties.Nacos(
                                    "127.0.0.1:8848", "public", "nacos", ""));
            A2aClientService service = new A2aClientService(factory, tracer, props);

            assertThatThrownBy(() -> service.ask("hi").block())
                    .isInstanceOf(RemoteTaskException.class)
                    .hasMessageContaining("FAILED");
        } finally {
            provider.close();
        }
    }
}
