package com.example.sandboxagent.sandbox.opensandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.sandboxagent.sandbox.SandboxEventBus;
import io.agentscope.harness.agent.sandbox.ExecResult;
import io.agentscope.harness.agent.sandbox.Sandbox;
import io.agentscope.harness.agent.sandbox.WorkspaceSpec;
import io.agentscope.harness.agent.sandbox.snapshot.LocalSnapshotSpec;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/**
 * 需要真实 OpenSandbox server + Docker 的 tracing 联调测试。
 *
 * <pre>
 * OPENSANDBOX_LIVE=true OPENSANDBOX_DOMAIN=127.0.0.1:8091 \
 *   mvn -pl sandbox-agent -Dtest=OpenSandboxTracingLiveTest test
 * </pre>
 *
 * <p>验证客户端适配层确实产生了 sandbox.start/create/exec/persist/kill span，且关键属性
 * （sandbox.id、sandbox.exit_code、sandbox.command）正确。server/execd 内部仍是黑盒，
 * 不在本测试范围内。
 */
@EnabledIfEnvironmentVariable(named = "OPENSANDBOX_LIVE", matches = "true")
class OpenSandboxTracingLiveTest {

    @TempDir Path snapshotDir;

    private InMemorySpanExporter exporter;
    private SdkTracerProvider provider;

    @BeforeEach
    void setUp() {
        exporter = InMemorySpanExporter.create();
        provider =
                SdkTracerProvider.builder()
                        .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                        .build();
        GlobalOpenTelemetry.resetForTest();
        GlobalOpenTelemetry.set(
                OpenTelemetrySdk.builder().setTracerProvider(provider).build());
    }

    @AfterEach
    void tearDown() {
        GlobalOpenTelemetry.resetForTest();
        provider.close();
    }

    @Test
    void emitsSandboxLifecycleAndExecSpans() throws Exception {
        String domain = env("OPENSANDBOX_DOMAIN", "127.0.0.1:8091");
        String image = env("OPENSANDBOX_IMAGE", "python:3.12");
        OpenSandboxClientOptions options =
                new OpenSandboxClientOptions(
                        domain, "http", "", image, "/workspace", 600, 300, "1", "1Gi");
        options.setTracingEnabled(true);
        SandboxEventBus bus = new SandboxEventBus(100);
        OpenSandboxSandboxClient client = new OpenSandboxSandboxClient(options, bus);

        WorkspaceSpec workspace = new WorkspaceSpec();
        workspace.setRoot("/workspace");
        Sandbox sandbox = client.create(workspace, new LocalSnapshotSpec(snapshotDir), options);

        boolean started = false;
        try {
            sandbox.start();
            started = true;
            ExecResult result = sandbox.exec(null, "echo hi", 30);
            assertThat(result.exitCode()).isZero();
            assertThat(result.stdout()).contains("hi");
        } finally {
            if (started) {
                sandbox.stop();
            }
            sandbox.shutdown();
        }

        List<SpanData> spans = exporter.getFinishedSpanItems();
        assertThat(names(spans))
                .contains(
                        "sandbox.start",
                        "sandbox.create",
                        "sandbox.exec",
                        "sandbox.persist",
                        "sandbox.kill");

        SpanData start = find(spans, "sandbox.start");
        assertThat(start.getAttributes().get(AttributeKey.stringKey("sandbox.session_id")))
                .isNotBlank();

        SpanData exec = find(spans, "sandbox.exec");
        assertThat(exec.getAttributes().get(AttributeKey.longKey("sandbox.exit_code")))
                .isEqualTo(0L);
        assertThat(exec.getAttributes().get(AttributeKey.stringKey("sandbox.command")))
                .contains("echo hi");
        assertThat(exec.getAttributes().get(AttributeKey.stringKey("sandbox.id")))
                .isNotBlank();

        SpanData kill = find(spans, "sandbox.kill");
        assertThat(kill.getAttributes().get(AttributeKey.stringKey("sandbox.id"))).isNotBlank();
    }

    private static List<String> names(List<SpanData> spans) {
        return spans.stream().map(SpanData::getName).toList();
    }

    private static SpanData find(List<SpanData> spans, String name) {
        return spans.stream()
                .filter(span -> span.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing span: " + name));
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
