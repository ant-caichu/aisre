package com.example.a2aclient.config;

import com.example.a2aclient.tracing.ConsoleSpanProcessor;
import com.example.a2aclient.tracing.TraceContextCarrier;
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
 * 客户端 OTel SDK 装配：与 a2a-server-agent 同构，仅控制台输出。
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

    @Bean
    public Tracer a2aTracer(OpenTelemetrySdk sdk) {
        return sdk.getTracer(TraceContextCarrier.INSTRUMENTATION_SCOPE);
    }
}
