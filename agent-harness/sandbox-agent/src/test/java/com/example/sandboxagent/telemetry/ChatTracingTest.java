package com.example.sandboxagent.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.tracing.OtelTracingMiddleware;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

class ChatTracingTest {

    private InMemorySpanExporter exporter;
    private SdkTracerProvider provider;

    @BeforeEach
    void setUp() {
        GlobalOpenTelemetry.resetForTest();
        exporter = InMemorySpanExporter.create();
        provider =
                SdkTracerProvider.builder()
                        .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                        .build();
        GlobalOpenTelemetry.set(
                OpenTelemetrySdk.builder().setTracerProvider(provider).build());
        // 与应用一致：注册 Reactor 的 ContextPropagationOperator
        new OtelTracingMiddleware();
    }

    @AfterEach
    void tearDown() {
        GlobalOpenTelemetry.resetForTest();
        provider.close();
    }

    @Test
    void sandboxSpanCreatedDuringSubscriptionStaysInChatTrace() {
        Span root = ChatTracing.start("chat.stream", Map.of("session.id", "s1"));
        Context context = Context.current().with(root);

        Flux<Integer> flux =
                ChatTracing.withSpan(
                        Flux.defer(
                                () -> {
                                    try {
                                        SandboxTelemetry.inSpan(
                                                "sandbox.start", Map.of(), span -> null);
                                    } catch (Exception e) {
                                        throw new RuntimeException(e);
                                    }
                                    return Flux.just(1);
                                }),
                        root,
                        context);

        StepVerifier.create(flux).expectNext(1).verifyComplete();

        List<SpanData> spans = exporter.getFinishedSpanItems();
        SpanData chat = find(spans, "chat.stream");
        SpanData sandbox = find(spans, "sandbox.start");
        assertThat(sandbox.getTraceId()).isEqualTo(chat.getTraceId());
        assertThat(sandbox.getParentSpanId()).isEqualTo(chat.getSpanId());
    }

    @Test
    void spanEndsAndRecordsErrorWhenStreamFails() {
        Span root = ChatTracing.start("chat.stream", Map.of());
        Context context = Context.current().with(root);

        Flux<Integer> flux =
                ChatTracing.withSpan(
                        Flux.error(new IllegalStateException("boom")), root, context);

        StepVerifier.create(flux).expectError(IllegalStateException.class).verify();

        SpanData chat = find(exporter.getFinishedSpanItems(), "chat.stream");
        assertThat(chat.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(chat.getEvents())
                .anySatisfy(event -> assertThat(event.getName()).isEqualTo("exception"));
    }

    @Test
    void spanEndsOnCancel() {
        Span root = ChatTracing.start("chat.stream", Map.of());
        Context context = Context.current().with(root);

        Flux<Integer> flux =
                ChatTracing.withSpan(Flux.just(1).concatWith(Flux.never()), root, context);

        StepVerifier.create(flux).expectNext(1).thenCancel().verify();

        assertThat(exporter.getFinishedSpanItems())
                .anySatisfy(span -> assertThat(span.getName()).isEqualTo("chat.stream"));
    }

    private static SpanData find(List<SpanData> spans, String name) {
        return spans.stream()
                .filter(span -> span.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing span: " + name));
    }
}
