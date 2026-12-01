package com.example.evalagent.config;

import com.example.evalagent.tracing.ConsoleSpanProcessor;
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
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OTel SDK 装配并注册为 GlobalOpenTelemetry —— 内核 OtelTracingMiddleware 只认全局入口
 * (javadoc: "configure an OpenTelemetry SDK through OpenTelemetrySdk.builder()...buildAndRegisterGlobal(),
 * then attach OtelTracingMiddleware"), 它每次订阅时才读 global, 因此在上下文 refresh 完成前注册即可。
 *
 * <p>processor 由 Spring 收集全部 {@link SpanProcessor} bean 后统一挂到 SdkTracerProvider：
 * OTLP BatchSpanProcessor 负责外发到 collector，ConsoleSpanProcessor 打印紧凑摘要。
 *
 * <p>GlobalOpenTelemetry 一个 JVM 只允许 set 一次(重复注册抛 IllegalStateException):
 * 本模块禁用 devtools; 测试若需重建上下文, 在 @BeforeAll 调 GlobalOpenTelemetry.resetForTest()。
 * destroyMethod=close 时 SDK 会 shutdown TracerProvider(内含 processor flush + exporter.shutdown)。
 */
@Configuration
@EnableConfigurationProperties(EvalOtelProperties.class)
public class OpenTelemetryConfiguration {

    private static final Logger log = LoggerFactory.getLogger(OpenTelemetryConfiguration.class);

    @Bean
    public Resource otelResource(EvalOtelProperties props) {
        return Resource.getDefault().toBuilder().put("service.name", props.serviceName()).build();
    }

    /** OTLP/HTTP（protobuf）外发到本机 collector。 */
    @Bean
    @ConditionalOnProperty(
            prefix = "eval.otel",
            name = "enabled",
            havingValue = "true",
            matchIfMissing = true)
    public OtlpHttpSpanExporter otlpSpanExporter(EvalOtelProperties props) {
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
            prefix = "eval.otel",
            name = "enabled",
            havingValue = "true",
            matchIfMissing = true)
    public BatchSpanProcessor otlpSpanProcessor(OtlpHttpSpanExporter otlpSpanExporter) {
        return BatchSpanProcessor.builder(otlpSpanExporter)
                .setMaxExportBatchSize(256)
                .setScheduleDelay(Duration.ofSeconds(2))
                .build();
    }

    /** web/demo 默认开启；EVAL_OTEL_CONSOLE=false 可关闭。 */
    @Bean
    @ConditionalOnProperty(
            prefix = "eval.otel",
            name = "console-enabled",
            havingValue = "true",
            matchIfMissing = true)
    public SpanProcessor consoleSpanProcessor() {
        log.info("[otel] console span output enabled");
        return new ConsoleSpanProcessor();
    }

    @Bean(destroyMethod = "close")
    public OpenTelemetrySdk openTelemetrySdk(List<SpanProcessor> processors, Resource resource) {
        SdkTracerProviderBuilder builder = SdkTracerProvider.builder().setResource(resource);
        processors.forEach(builder::addSpanProcessor);
        SdkTracerProvider tracerProvider = builder.build();
        try {
            return OpenTelemetrySdk.builder()
                    .setTracerProvider(tracerProvider)
                    .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
                    .buildAndRegisterGlobal();
        } catch (IllegalStateException alreadyRegistered) {
            tracerProvider.shutdown();
            throw new IllegalStateException(
                    "GlobalOpenTelemetry 已被注册(同一 JVM 只允许一次)。检查: 1) 不要在同一 JVM 并行启动两个"
                            + " Spring 上下文; 2) 不要添加 devtools; 3) 测试环境在 @BeforeAll 调用"
                            + " GlobalOpenTelemetry.resetForTest()。",
                    alreadyRegistered);
        }
    }
}
