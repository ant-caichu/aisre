package com.example.evalagent.tracing;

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

    private static SpanData span(String scope) {
        return TestSpanData.builder()
                .setName("invoke_agent evalu-demo-agent")
                .setKind(SpanKind.INTERNAL)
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
                                .put("gen_ai.operation.name", "invoke_agent")
                                .put("gen_ai.agent.name", "evalu-demo-agent")
                                .put("eval.session.id", "web-abc12345")
                                .put("eval.kb.hit.count", 2L)
                                .put("agentscope.function.input", "x".repeat(5000))
                                .put("gen_ai.output.messages", "y".repeat(5000))
                                .build())
                .setInstrumentationScopeInfo(InstrumentationScopeInfo.create(scope))
                .build();
    }

    @Test
    void formatsCompactSummaryWithWhitelistedAttributesOnly() {
        String line = ConsoleSpanProcessor.format(span("io.agentscope"));

        assertThat(line)
                .contains("[span] invoke_agent evalu-demo-agent")
                .contains("trace=" + TRACE_ID)
                .contains("span=" + SPAN_ID)
                .contains("parent=-")
                .contains("12ms")
                .contains("| OK")
                .contains("eval.session.id=web-abc12345")
                .contains("eval.kb.hit.count=2")
                .doesNotContain("agentscope.function.input")
                .doesNotContain("gen_ai.output.messages")
                .doesNotContain("xxxxx")
                .doesNotContain("yyyyy");
    }

    @Test
    void ignoresNonAgentscopeSpans() {
        assertThat(ConsoleSpanProcessor.format(span("io.opentelemetry.okhttp"))).isNull();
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
