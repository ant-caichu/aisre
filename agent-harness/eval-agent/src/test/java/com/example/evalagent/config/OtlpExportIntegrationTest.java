package com.example.evalagent.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class OtlpExportIntegrationTest {

    @Test
    void sendsProtobufToConfiguredTracesEndpoint() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> contentType = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        server.createContext(
                "/v1/traces",
                exchange -> {
                    path.set(exchange.getRequestURI().getPath());
                    contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
                    body.set(
                            new String(
                                    exchange.getRequestBody().readAllBytes(),
                                    StandardCharsets.UTF_8));
                    exchange.sendResponseHeaders(200, -1);
                    exchange.close();
                });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/traces";
            EvalOtelProperties props = new EvalOtelProperties(true, endpoint, "eval-agent", 5);
            OtlpHttpSpanExporter exporter =
                    new OpenTelemetryConfiguration().otlpSpanExporter(props);

            SdkTracerProvider provider =
                    SdkTracerProvider.builder()
                            .setResource(
                                    Resource.getDefault().toBuilder()
                                            .put("service.name", "eval-agent")
                                            .build())
                            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                            .build();
            Tracer tracer = provider.get("test");
            tracer.spanBuilder("invoke_agent evalu-demo-agent").startSpan().end();
            assertThat(provider.forceFlush().join(5, TimeUnit.SECONDS).isSuccess()).isTrue();
            provider.shutdown().join(5, TimeUnit.SECONDS);

            assertThat(path.get()).isEqualTo("/v1/traces");
            assertThat(contentType.get()).startsWith("application/x-protobuf");
            assertThat(body.get())
                    .contains("eval-agent")
                    .contains("invoke_agent evalu-demo-agent");
        } finally {
            server.stop(0);
        }
    }
}
