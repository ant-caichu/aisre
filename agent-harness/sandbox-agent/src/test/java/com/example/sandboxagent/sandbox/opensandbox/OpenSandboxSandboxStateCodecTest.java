package com.example.sandboxagent.sandbox.opensandbox;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.harness.agent.sandbox.Sandbox;
import io.agentscope.harness.agent.sandbox.SandboxState;
import io.agentscope.harness.agent.sandbox.WorkspaceSpec;
import io.agentscope.harness.agent.sandbox.snapshot.NoopSnapshotSpec;
import org.junit.jupiter.api.Test;

class OpenSandboxSandboxStateCodecTest {

    private static OpenSandboxClientOptions options() {
        return new OpenSandboxClientOptions(
                "127.0.0.1:8091", "http", "", "python:3.12", "/workspace", 600, 300, "1", "2Gi");
    }

    @Test
    void stateSurvivesJacksonRoundTripWithTypeDiscriminator() {
        OpenSandboxSandboxClient client = new OpenSandboxSandboxClient(options(), null);
        WorkspaceSpec workspace = new WorkspaceSpec();
        workspace.setRoot("/workspace");
        Sandbox sandbox = client.create(workspace, new NoopSnapshotSpec(), options());

        OpenSandboxSandboxState state = (OpenSandboxSandboxState) sandbox.getState();
        state.setSandboxId("sbx-abc-123");
        state.setWorkspaceRootReady(true);

        String json = client.serializeState(state);
        assertThat(json).contains("\"type\":\"opensandbox\"");
        assertThat(json).contains("\"sandboxId\":\"sbx-abc-123\"");
        assertThat(json).contains("\"image\":\"python:3.12\"");

        SandboxState restored = client.deserializeState(json);
        assertThat(restored).isInstanceOf(OpenSandboxSandboxState.class);
        OpenSandboxSandboxState openSandbox = (OpenSandboxSandboxState) restored;
        assertThat(openSandbox.getSandboxId()).isEqualTo("sbx-abc-123");
        assertThat(openSandbox.getWorkspaceRoot()).isEqualTo("/workspace");
        assertThat(openSandbox.getImage()).isEqualTo("python:3.12");
        assertThat(openSandbox.isWorkspaceRootReady()).isTrue();
        assertThat(openSandbox.getWorkspaceSpec().getRoot()).isEqualTo("/workspace");
    }

    @Test
    void resumeRejectsForeignStateType() {
        OpenSandboxSandboxClient client = new OpenSandboxSandboxClient(options(), null);
        SandboxState foreign =
                new io.agentscope.harness.agent.sandbox.impl.docker.DockerSandboxState();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> client.resume(foreign))
                .isInstanceOf(io.agentscope.harness.agent.sandbox.SandboxException.class)
                .hasMessageContaining("OpenSandboxSandboxState");
    }

    @Test
    void nativeFileTransferOnlyAcceptsWorkspaceSubtree() {
        OpenSandboxSandboxClient client = new OpenSandboxSandboxClient(options(), null);
        WorkspaceSpec workspace = new WorkspaceSpec();
        workspace.setRoot("/workspace");
        OpenSandboxSandbox sandbox =
                (OpenSandboxSandbox) client.create(workspace, new NoopSnapshotSpec(), options());

        assertThat(sandbox.supportsFileTransfer("src/a.py")).isTrue();
        assertThat(sandbox.supportsFileTransfer("/workspace/src/a.py")).isTrue();
        assertThat(sandbox.supportsFileTransfer("/workspace")).isTrue();
        assertThat(sandbox.supportsFileTransfer("/etc/passwd")).isFalse();
        assertThat(sandbox.supportsFileTransfer("../escape.txt")).isFalse();
        assertThat(sandbox.supportsFileTransfer("src/../../escape.txt")).isFalse();
    }
}
