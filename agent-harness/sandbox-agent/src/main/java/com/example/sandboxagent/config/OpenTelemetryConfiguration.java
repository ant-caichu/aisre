package com.example.sandboxagent.config;

import com.example.sandboxagent.tracing.ConsoleSpanProcessor;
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
 * OTel SDK 装配并注册为 GlobalOpenTelemetry。
 *
 * <p>AgentScope 内核的 {@code OtelTracingMiddleware} 在每次订阅时读取全局入口，因此必须先完成
 * 这里的注册；它同时负责注册 Reactor 的 {@code ContextPropagationOperator}。OTLP 外发用
 * BatchSpanProcessor，控制台摘要用 ConsoleSpanProcessor；两者都可以按配置关闭。
 *
 * <p>{@code GlobalOpenTelemetry} 一个 JVM 只允许注册一次：不要在同一 JVM 并行启动两个 Spring
 * 上下文，也不要引入 devtools；测试重建上下文时在 @BeforeAll/@BeforeEach 调
 * {@code GlobalOpenTelemetry.resetForTest()}。
 */
@Configuration
@ConditionalOnProperty(
        prefix = "sandbox-agent.otel",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
public class OpenTelemetryConfiguration {

    private static final Logger log = LoggerFactory.getLogger(OpenTelemetryConfiguration.class);

    @Bean
    public Resource sandboxOtelResource(SandboxOtelProperties props) {
        return Resource.getDefault()
                .toBuilder()
                .put("service.name", props.serviceName())
                .build();
    }

    /** OTLP/HTTP（protobuf）外发到本机 collector。 */
    @Bean
    @ConditionalOnProperty(
            prefix = "sandbox-agent.otel",
            name = "enabled",
            havingValue = "true",
            matchIfMissing = true)
    public OtlpHttpSpanExporter otlpSpanExporter(SandboxOtelProperties props) {
        log.info(
                "[otel] OTLP HTTP export -> {} (service.name={})",
                props.endpoint(),
                props.serviceName());
        return OtlpHttpSpanExporter.builder()
                .setEndpoint(props.endpoint())
                .setTimeout(Duration.ofSeconds(props.exportTimeoutSeconds()))
                .build();
    }

    @Bean
    @ConditionalOnProperty(
            prefix = "sandbox-agent.otel",
            name = "enabled",
            havingValue = "true",
            matchIfMissing = true)
    public BatchSpanProcessor otlpSpanProcessor(OtlpHttpSpanExporter otlpSpanExporter) {
        return BatchSpanProcessor.builder(otlpSpanExporter)
                .setMaxExportBatchSize(256)
                .setScheduleDelay(Duration.ofSeconds(2))
                .build();
    }

    @Bean
    @ConditionalOnProperty(
            prefix = "sandbox-agent.otel",
            name = "console-enabled",
            havingValue = "true",
            matchIfMissing = true)
    public SpanProcessor consoleSpanProcessor() {
        log.info("[otel] console span output enabled");
        return new ConsoleSpanProcessor();
    }

    @Bean(destroyMethod = "close")
    public OpenTelemetrySdk sandboxOpenTelemetrySdk(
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
                    "GlobalOpenTelemetry 已被注册(同一 JVM 只允许一次)。检查: 1) 不要在同一 JVM"
                            + " 并行启动两个 Spring 上下文; 2) 不要添加 devtools; 3) 测试环境在"
                            + " @BeforeAll/@BeforeEach 调用 GlobalOpenTelemetry.resetForTest()。",
                    alreadyRegistered);
        }
    }
}
