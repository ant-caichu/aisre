package com.example.sandboxagent.telemetry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.trace.StatusCode;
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

class SandboxTelemetryTest {

    private InMemorySpanExporter exporter;
    private SdkTracerProvider provider;

    @BeforeEach
    void setUp() {
        exporter = InMemorySpanExporter.create();
        provider =
                SdkTracerProvider.builder()
                        .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                        .build();
        GlobalOpenTelemetry.set(
                OpenTelemetrySdk.builder().setTracerProvider(provider).build());
    }

    @AfterEach
    void tearDown() {
        GlobalOpenTelemetry.resetForTest();
        provider.close();
    }

    @Test
    void inSpanCreatesSpanWithAttributes() throws Exception {
        SandboxTelemetry.inSpan(
                "sandbox.exec",
                Map.of("sandbox.id", "abc", "sandbox.exit_code", 0),
                span -> null);

        List<SpanData> spans = exporter.getFinishedSpanItems();
        assertThat(spans).hasSize(1);
        SpanData span = spans.get(0);
        assertThat(span.getName()).isEqualTo("sandbox.exec");
        assertThat(span.getInstrumentationScopeInfo().getName())
                .isEqualTo(SandboxTelemetry.INSTRUMENTATION_SCOPE);
        assertThat(span.getAttributes().get(io.opentelemetry.api.common.AttributeKey.stringKey("sandbox.id")))
                .isEqualTo("abc");
        assertThat(span.getAttributes().get(io.opentelemetry.api.common.AttributeKey.longKey("sandbox.exit_code")))
                .isEqualTo(0L);
    }

    @Test
    void nestedSpansShareTraceAndParent() throws Exception {
        SandboxTelemetry.inSpan(
                "sandbox.start",
                Map.of(),
                outer -> {
                    SandboxTelemetry.inSpan("sandbox.create", Map.of(), inner -> null);
                    return null;
                });

        List<SpanData> spans = exporter.getFinishedSpanItems();
        assertThat(spans).hasSize(2);
        SpanData outer = find(spans, "sandbox.start");
        SpanData inner = find(spans, "sandbox.create");
        assertThat(inner.getTraceId()).isEqualTo(outer.getTraceId());
        assertThat(inner.getParentSpanId()).isEqualTo(outer.getSpanId());
    }

    @Test
    void inSpanRecordsExceptionAndErrorStatus() {
        assertThatThrownBy(
                        () ->
                                SandboxTelemetry.inSpan(
                                        "sandbox.exec",
                                        Map.of(),
                                        (SandboxTelemetry.SpanBody<Void>)
                                                span -> {
                                                    throw new IllegalStateException("boom");
                                                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("boom");

        List<SpanData> spans = exporter.getFinishedSpanItems();
        assertThat(spans).hasSize(1);
        SpanData span = spans.get(0);
        assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(span.getStatus().getDescription()).isEqualTo("boom");
        assertThat(span.getEvents())
                .anySatisfy(event -> assertThat(event.getName()).isEqualTo("exception"));
    }

    @Test
    void truncateKeepsShortValuesAndCutsLongValues() {
        assertThat(SandboxTelemetry.truncate("abc", 8)).isEqualTo("abc");
        String truncated = SandboxTelemetry.truncate("x".repeat(1000), 512);
        assertThat(truncated).hasSize(513).endsWith("…");
    }

    private static SpanData find(List<SpanData> spans, String name) {
        return spans.stream()
                .filter(span -> span.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
