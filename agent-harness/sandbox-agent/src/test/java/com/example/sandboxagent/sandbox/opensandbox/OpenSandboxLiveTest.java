package com.example.sandboxagent.sandbox.opensandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.sandboxagent.sandbox.SandboxEvent;
import com.example.sandboxagent.sandbox.SandboxEventBus;
import com.example.sandboxagent.sandbox.SandboxEventType;
import io.agentscope.harness.agent.sandbox.ExecResult;
import io.agentscope.harness.agent.sandbox.Sandbox;
import io.agentscope.harness.agent.sandbox.WorkspaceSpec;
import io.agentscope.harness.agent.sandbox.snapshot.LocalSnapshotSpec;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/**
 * 需要真实 OpenSandbox server + Docker 的联调测试。
 *
 * <pre>
 * OPENSANDBOX_LIVE=true OPENSANDBOX_DOMAIN=127.0.0.1:8091 \
 *   mvn -pl sandbox-agent -Dtest=OpenSandboxLiveTest test
 * </pre>
 *
 * <p>验证三件普通单测覆盖不到的事：
 * 1) OpenSandbox SDK 能在 Java 17 下创建容器并执行命令；
 * 2) 我们实现的 AgentScope Sandbox SPI（start/exec/stop/shutdown）契约成立；
 * 3) 容器销毁后，工作区能从 tar 快照恢复到新容器（跨 call 连续性的核心假设）。
 *
 * <p>默认跳过，CI 不会因为没起 Docker/OpenSandbox 而失败。
 */
@EnabledIfEnvironmentVariable(named = "OPENSANDBOX_LIVE", matches = "true")
class OpenSandboxLiveTest {

    @TempDir Path snapshotDir;

    @Test
    void execStopKillThenResumeFromSnapshotInNewContainer() throws Exception {
        String domain = env("OPENSANDBOX_DOMAIN", "127.0.0.1:8091");
        String image = env("OPENSANDBOX_IMAGE", "python:3.12");
        OpenSandboxClientOptions options =
                new OpenSandboxClientOptions(
                        domain, "http", "", image, "/workspace", 600, 300, "1", "1Gi");
        SandboxEventBus bus = new SandboxEventBus(100);
        OpenSandboxSandboxClient client = new OpenSandboxSandboxClient(options, bus);

        WorkspaceSpec workspace = new WorkspaceSpec();
        workspace.setRoot("/workspace");
        Sandbox first = client.create(workspace, new LocalSnapshotSpec(snapshotDir), options);
        String firstId;
        boolean firstStarted = false;
        try {
            first.start();
            firstStarted = true;
            firstId = ((OpenSandboxSandboxState) first.getState()).getSandboxId();
            assertThat(firstId).isNotBlank();

            ExecResult result =
                    first.exec(
                            null,
                            "mkdir -p /workspace/src && printf 'print(6*7)\\n' > /workspace/src/a.py && python3 /workspace/src/a.py",
                            120);
            assertThat(result.exitCode()).isZero();
            assertThat(result.stdout()).contains("42");

            // 走 SandboxFileTransfer 原生上传（Harness 的 write_file 会优先走这条路径）
            ((OpenSandboxSandbox) first)
                    .uploadFile("src/uploaded.py", "print('uploaded')\n".getBytes());
            ExecResult uploaded = first.exec(null, "python3 src/uploaded.py", 60);
            assertThat(uploaded.exitCode()).isZero();
            assertThat(uploaded.stdout()).contains("uploaded");
        } finally {
            if (firstStarted) {
                first.stop();
            }
            first.shutdown();
        }

        // 容器已 kill，但状态和 tar 快照还在：模拟下一轮 agent call 的 resume 路径
        String stateJson = client.serializeState(first.getState());
        Sandbox second = client.resume(client.deserializeState(stateJson));
        String secondId;
        try {
            second.start();
            secondId = ((OpenSandboxSandboxState) second.getState()).getSandboxId();
            assertThat(secondId).isNotBlank().isNotEqualTo(firstId);

            ExecResult restored = second.exec(null, "cat /workspace/src/a.py", 60);
            assertThat(restored.exitCode()).isZero();
            assertThat(restored.stdout()).contains("print(6*7)");

            ExecResult restoredUpload = second.exec(null, "cat /workspace/src/uploaded.py", 60);
            assertThat(restoredUpload.exitCode()).isZero();
            assertThat(restoredUpload.stdout()).contains("uploaded");
        } finally {
            second.shutdown();
        }

        List<SandboxEventType> types =
                bus.recent(100).stream().map(SandboxEvent::type).toList();
        assertThat(types)
                .contains(
                        SandboxEventType.SANDBOX_CREATED,
                        SandboxEventType.EXEC,
                        SandboxEventType.WORKSPACE_PERSIST,
                        SandboxEventType.SANDBOX_KILLED);
        assertThat(bus.recent(100))
                .filteredOn(e -> e.type() == SandboxEventType.SANDBOX_RECREATED)
                .isNotEmpty();
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
