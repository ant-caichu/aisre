package com.example.a2aserver.tracing;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.sdk.common.InstrumentationScopeInfo;
import io.opentelemetry.sdk.testing.trace.TestSpanData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import org.junit.jupiter.api.Test;

class ConsoleSpanProcessorTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String SPAN_ID = "00f067aa0ba902b7";

    private static SpanData span(String scope, SpanKind kind) {
        return TestSpanData.builder()
                .setName("a2a.server.handle order-specialist")
                .setKind(kind)
                .setSpanContext(
                        SpanContext.create(
                                TRACE_ID,
                                SPAN_ID,
                                TraceFlags.getDefault(),
                                TraceState.getDefault()))
                .setStartEpochNanos(1_000_000_000L)
                .setEndEpochNanos(1_012_345_000L)
                .setStatus(StatusData.ok())
                .setHasEnded(true)
                .setAttributes(
                        Attributes.builder()
                                .put("a2a.protocol", "jsonrpc")
                                .put("a2a.task.id", "task-1")
                                .put("gen_ai.operation.name", "invoke_agent")
                                .put("agentscope.function.input", "x".repeat(5000))
                                .build())
                .setInstrumentationScopeInfo(InstrumentationScopeInfo.create(scope))
                .build();
    }

    @Test
    void formatsAgentscopeSpansWithKindAndWhitelistedAttributes() {
        String line = ConsoleSpanProcessor.format(span("io.agentscope", SpanKind.INTERNAL));

        assertThat(line)
                .contains("[span] a2a.server.handle order-specialist")
                .contains("trace=" + TRACE_ID)
                .contains("span=" + SPAN_ID)
                .contains("parent=-")
                .contains("12ms")
                .contains("| OK")
                .contains("kind=INTERNAL")
                .contains("a2a.protocol=jsonrpc")
                .contains("a2a.task.id=task-1")
                .doesNotContain("agentscope.function.input");
    }

    @Test
    void formatsOwnInstrumentationScopeSpans() {
        String line = ConsoleSpanProcessor.format(span("com.example.a2a", SpanKind.CLIENT));

        assertThat(line).isNotNull();
        assertThat(line).contains("kind=CLIENT");
    }

    @Test
    void ignoresUnrelatedScopes() {
        assertThat(ConsoleSpanProcessor.format(span("io.opentelemetry.okhttp", SpanKind.CLIENT)))
                .isNull();
    }

    @Test
    void processorReportsSuccessOnLifecycleCalls() {
        ConsoleSpanProcessor processor = new ConsoleSpanProcessor();
        assertThat(processor.isStartRequired()).isFalse();
        assertThat(processor.isEndRequired()).isTrue();
        assertThat(processor.forceFlush().isSuccess()).isTrue();
        assertThat(processor.shutdown().isSuccess()).isTrue();
    }
}
