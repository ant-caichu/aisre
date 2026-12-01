package com.example.longtask.config;

import com.example.longtask.tracing.ConsoleSpanProcessor;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SdkTracerProviderBuilder;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OTel SDK 装配并注册为 GlobalOpenTelemetry：内核 {@code OtelTracingMiddleware} 每次订阅时
 * 读取全局入口。默认只开控制台 span 摘要，不往 collector 外发；需要 OTLP 时把
 * {@code long-task-agent.otel-export-enabled} 设为 true。
 */
@Configuration
@ConditionalOnProperty(
        prefix = "long-task-agent",
        name = "otel-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class OpenTelemetryConfiguration {

    private static final Logger log = LoggerFactory.getLogger(OpenTelemetryConfiguration.class);

    @Bean
    public Resource longTaskOtelResource(LongTaskAgentProperties props) {
        return Resource.getDefault()
                .toBuilder()
                .put("service.name", props.otelServiceName())
                .build();
    }

    @Bean
    @ConditionalOnProperty(
            prefix = "long-task-agent",
            name = "otel-export-enabled",
            havingValue = "true")
    public OtlpHttpSpanExporter longTaskOtlpSpanExporter(LongTaskAgentProperties props) {
        log.info("[otel] OTLP HTTP export -> {}", props.otelEndpoint());
        return OtlpHttpSpanExporter.builder()
                .setEndpoint(props.otelEndpoint())
                .setTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Bean
    @ConditionalOnProperty(
            prefix = "long-task-agent",
            name = "otel-export-enabled",
            havingValue = "true")
    public BatchSpanProcessor longTaskOtlpSpanProcessor(OtlpHttpSpanExporter exporter) {
        return BatchSpanProcessor.builder(exporter)
                .setMaxExportBatchSize(256)
                .setScheduleDelay(Duration.ofSeconds(2))
                .build();
    }

    @Bean
    @ConditionalOnProperty(
            prefix = "long-task-agent",
            name = "otel-console-enabled",
            havingValue = "true",
            matchIfMissing = true)
    public SpanProcessor longTaskConsoleSpanProcessor() {
        log.info("[otel] console span output enabled");
        return new ConsoleSpanProcessor();
    }

    @Bean(destroyMethod = "close")
    public OpenTelemetrySdk longTaskOpenTelemetrySdk(
            List<SpanProcessor> processors, Resource resource) {
        SdkTracerProviderBuilder builder = SdkTracerProvider.builder().setResource(resource);
        processors.forEach(builder::addSpanProcessor);
        SdkTracerProvider tracerProvider = builder.build();
        try {
            return OpenTelemetrySdk.builder()
                    .setTracerProvider(tracerProvider)
                    .setPropagators(
                            ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
                    .buildAndRegisterGlobal();
        } catch (IllegalStateException alreadyRegistered) {
            tracerProvider.shutdown();
            throw new IllegalStateException(
                    "GlobalOpenTelemetry 已被注册(同一 JVM 只允许一次)。不要在同一 JVM 并行启动两个"
                            + " Spring 上下文；测试环境在 @BeforeAll 调用 GlobalOpenTelemetry.resetForTest()。",
                    alreadyRegistered);
        }
    }
}
