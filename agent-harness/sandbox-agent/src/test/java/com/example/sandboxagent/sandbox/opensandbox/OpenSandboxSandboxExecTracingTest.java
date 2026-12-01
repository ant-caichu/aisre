package com.example.sandboxagent.sandbox.opensandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.alibaba.opensandbox.sandbox.Sandbox;
import com.alibaba.opensandbox.sandbox.domain.models.execd.executions.Execution;
import com.alibaba.opensandbox.sandbox.domain.models.execd.executions.RunCommandRequest;
import com.alibaba.opensandbox.sandbox.domain.services.Commands;
import io.agentscope.harness.agent.sandbox.ExecResult;
import io.agentscope.harness.agent.sandbox.SandboxException;
import io.agentscope.harness.agent.sandbox.WorkspaceSpec;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.lang.reflect.Field;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OpenSandboxSandboxExecTracingTest {

    private InMemorySpanExporter exporter;
    private SdkTracerProvider provider;
    private Commands commands;
    private OpenSandboxSandbox sandbox;

    @BeforeEach
    void setUp() throws Exception {
        GlobalOpenTelemetry.resetForTest();
        exporter = InMemorySpanExporter.create();
        provider =
                SdkTracerProvider.builder()
                        .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                        .build();
        GlobalOpenTelemetry.set(
                OpenTelemetrySdk.builder().setTracerProvider(provider).build());

        Sandbox sdkSandbox = mock(Sandbox.class);
        when(sdkSandbox.getId()).thenReturn("sandbox-1");
        commands = mock(Commands.class);
        when(sdkSandbox.commands()).thenReturn(commands);

        OpenSandboxSandboxState state = new OpenSandboxSandboxState();
        state.setSessionId("sandbox-session-1");
        state.setWorkspaceRoot("/workspace");
        WorkspaceSpec workspaceSpec = new WorkspaceSpec();
        workspaceSpec.setRoot("/workspace");
        state.setWorkspaceSpec(workspaceSpec);

        sandbox = new OpenSandboxSandbox(state, null, null);
        Field handle = OpenSandboxSandbox.class.getDeclaredField("handle");
        handle.setAccessible(true);
        handle.set(sandbox, sdkSandbox);
    }

    @AfterEach
    void tearDown() {
        GlobalOpenTelemetry.resetForTest();
        provider.close();
    }

    @Test
    void execSpanRecordsExitCodeCommandAndSandboxId() throws Exception {
        Execution execution = new Execution();
        execution.setExitCode(0);
        when(commands.run(any(RunCommandRequest.class))).thenReturn(execution);

        ExecResult result = sandbox.exec(null, "echo hi", 30);

        assertThat(result.exitCode()).isZero();
        SpanData span = find("sandbox.exec");
        assertThat(span.getAttributes().get(AttributeKey.stringKey("sandbox.id")))
                .isEqualTo("sandbox-1");
        assertThat(span.getAttributes().get(AttributeKey.stringKey("sandbox.command")))
                .isEqualTo("echo hi");
        assertThat(span.getAttributes().get(AttributeKey.longKey("sandbox.exit_code")))
                .isEqualTo(0L);
        assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.UNSET);
    }

    @Test
    void nonZeroExitKeepsSpanUnsetButThrows() {
        Execution execution = new Execution();
        execution.setExitCode(7);
        when(commands.run(any(RunCommandRequest.class))).thenReturn(execution);

        assertThatThrownBy(() -> sandbox.exec(null, "false", 30))
                .isInstanceOf(SandboxException.ExecException.class);

        SpanData span = find("sandbox.exec");
        assertThat(span.getAttributes().get(AttributeKey.longKey("sandbox.exit_code")))
                .isEqualTo(7L);
        assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.UNSET);
    }

    @Test
    void thrownExceptionMarksSpanError() {
        when(commands.run(any(RunCommandRequest.class))).thenThrow(new RuntimeException("boom"));

        assertThatThrownBy(() -> sandbox.exec(null, "echo hi", 30))
                .isInstanceOf(SandboxException.class);

        SpanData span = find("sandbox.exec");
        assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(span.getEvents())
                .anySatisfy(event -> assertThat(event.getName()).isEqualTo("exception"));
    }

    private SpanData find(String name) {
        return exporter.getFinishedSpanItems().stream()
                .filter(span -> span.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing span: " + name));
    }
}
