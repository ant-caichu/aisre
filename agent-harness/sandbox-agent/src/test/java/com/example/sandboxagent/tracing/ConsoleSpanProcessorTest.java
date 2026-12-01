package com.example.sandboxagent.tracing;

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

    private static SpanData span(String scope, String name, Attributes attributes) {
        return TestSpanData.builder()
                .setName(name)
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
                .setAttributes(attributes)
                .setInstrumentationScopeInfo(InstrumentationScopeInfo.create(scope))
                .build();
    }

    @Test
    void formatsAgentscopeSpanWithWhitelistedAttributesOnly() {
        SpanData data =
                span(
                        "io.agentscope",
                        "invoke_agent sandbox-code-agent",
                        Attributes.builder()
                                .put("gen_ai.operation.name", "invoke_agent")
                                .put("gen_ai.agent.name", "sandbox-code-agent")
                                .put("gen_ai.usage.input_tokens", 11L)
                                .put("agentscope.function.input", "x".repeat(5000))
                                .put("gen_ai.output.messages", "y".repeat(5000))
                                .build());

        String line = ConsoleSpanProcessor.format(data);

        assertThat(line)
                .contains("[span] invoke_agent sandbox-code-agent")
                .contains("trace=" + TRACE_ID)
                .contains("span=" + SPAN_ID)
                .contains("parent=-")
                .contains("12ms")
                .contains("| OK")
                .contains("gen_ai.agent.name=sandbox-code-agent")
                .contains("gen_ai.usage.input_tokens=11")
                .doesNotContain("agentscope.function.input")
                .doesNotContain("gen_ai.output.messages")
                .doesNotContain("xxxxx")
                .doesNotContain("yyyyy");
    }

    @Test
    void formatsSandboxSpanWithWhitelistedAttributesOnly() {
        SpanData data =
                span(
                        "com.example.sandboxagent.sandbox",
                        "sandbox.exec",
                        Attributes.builder()
                                .put("sandbox.id", "19e5a616-b403-4ed0-af14-6e5a742fcb0d")
                                .put("sandbox.exit_code", 0L)
                                .put("sandbox.command", "echo hello")
                                .put("sandbox.output", "z".repeat(5000))
                                .build());

        String line = ConsoleSpanProcessor.format(data);

        assertThat(line)
                .contains("[span] sandbox.exec")
                .contains("sandbox.id=19e5a616-b403-4ed0-af14-6e5a742fcb0d")
                .contains("sandbox.exit_code=0")
                .contains("sandbox.command=echo hello")
                .doesNotContain("sandbox.output")
                .doesNotContain("zzzzz");
    }

    @Test
    void ignoresOtherScopes() {
        SpanData data =
                span("io.opentelemetry.okhttp", "HTTP GET", Attributes.empty());

        assertThat(ConsoleSpanProcessor.format(data)).isNull();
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
