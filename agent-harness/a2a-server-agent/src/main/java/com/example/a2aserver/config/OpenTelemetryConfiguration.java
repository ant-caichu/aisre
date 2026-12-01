package com.example.a2aserver.config;

import com.example.a2aserver.tracing.ConsoleSpanProcessor;
import com.example.a2aserver.tracing.TraceContextCarrier;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SdkTracerProviderBuilder;
import io.opentelemetry.sdk.trace.SpanProcessor;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OTel SDK 装配并注册为 GlobalOpenTelemetry。
 *
 * <p>与 eval-agent 的差异：本模块只要控制台，不挂 OTLP exporter/BatchSpanProcessor。
 * 内核 {@code OtelTracingMiddleware} 每次订阅读取 GlobalOpenTelemetry，
 * 因此必须在任何 agent 执行前完成 {@code buildAndRegisterGlobal()}。
 */
@Configuration
public class OpenTelemetryConfiguration {

    private static final Logger log = LoggerFactory.getLogger(OpenTelemetryConfiguration.class);

    @Bean
    public Resource otelResource(A2aOtelProperties props) {
        return Resource.getDefault().toBuilder().put("service.name", props.serviceName()).build();
    }

    @Bean
    @ConditionalOnProperty(
            prefix = "a2a.otel",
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
        return OpenTelemetrySdk.builder()
                .setTracerProvider(tracerProvider)
                .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
                .buildAndRegisterGlobal();
    }

    /** 自定义 a2a.* span 使用的 tracer；依赖 SDK bean 以保证全局 provider 已注册。 */
    @Bean
    public Tracer a2aTracer(OpenTelemetrySdk sdk) {
        return sdk.getTracer(TraceContextCarrier.INSTRUMENTATION_SCOPE);
    }
}
