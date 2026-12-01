package com.example.sandboxagent.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.sandboxagent.telemetry.SandboxTelemetry;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class OpenTelemetryConfigurationTest {

    @AfterEach
    void tearDown() {
        GlobalOpenTelemetry.resetForTest();
    }

    @Test
    void disabledDoesNotCreateSdkBean() {
        new ApplicationContextRunner()
                .withUserConfiguration(OpenTelemetryConfiguration.class)
                .withPropertyValues("sandbox-agent.otel.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(OpenTelemetrySdk.class));
    }

    @Test
    void registeredSdkExportsSandboxSpans() throws Exception {
        GlobalOpenTelemetry.resetForTest();
        InMemorySpanExporter exporter = InMemorySpanExporter.create();
        Resource resource =
                Resource.getDefault()
                        .toBuilder()
                        .put("service.name", "sandbox-agent")
                        .build();

        OpenTelemetrySdk sdk =
                new OpenTelemetryConfiguration()
                        .sandboxOpenTelemetrySdk(
                                List.of(SimpleSpanProcessor.create(exporter)), resource);
        try {
            SandboxTelemetry.inSpan(
                    "sandbox.exec", Map.of("sandbox.id", "abc"), span -> null);

            List<SpanData> spans = exporter.getFinishedSpanItems();
            assertThat(spans).hasSize(1);
            assertThat(
                            spans.get(0)
                                    .getResource()
                                    .getAttribute(AttributeKey.stringKey("service.name")))
                    .isEqualTo("sandbox-agent");
            assertThat(spans.get(0).getName()).isEqualTo("sandbox.exec");
        } finally {
            sdk.close();
        }
    }
}
