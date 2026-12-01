package com.example.sandboxagent.sandbox.opensandbox;

import com.example.sandboxagent.sandbox.SandboxEventBus;
import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;
import io.agentscope.harness.agent.sandbox.SandboxClient;
import io.agentscope.harness.agent.sandbox.SandboxClientOptions;
import io.agentscope.harness.agent.sandbox.WorkspaceSpec;
import io.agentscope.harness.agent.sandbox.snapshot.SandboxSnapshotSpec;

/**
 * 把 OpenSandbox 接入 HarnessAgent 的声明式入口：
 *
 * <pre>{@code
 * HarnessAgent.builder()
 *     .filesystem(new OpenSandboxFilesystemSpec(options, new LocalSnapshotSpec(snapshotDir), bus))
 *     ...
 * }</pre>
 *
 * <p>{@link SandboxFilesystemSpec#toSandboxContext} 会调用这里的 createClient/clientOptions/
 * snapshotSpec/workspaceSpec，Harness 随后自行装配 SandboxBackedFilesystem、文件工具、
 * shell 工具与 SandboxLifecycleMiddleware。业务代码不需要手写这些胶水。
 */
public class OpenSandboxFilesystemSpec extends SandboxFilesystemSpec {

    private final OpenSandboxClientOptions options;
    private final SandboxEventBus eventBus;
    private SandboxClient<?> client;
    private SandboxSnapshotSpec snapshotSpec;
    private WorkspaceSpec workspaceSpec;

    public OpenSandboxFilesystemSpec(
            OpenSandboxClientOptions options,
            SandboxSnapshotSpec snapshotSpec,
            SandboxEventBus eventBus) {
        this.options = options;
        this.snapshotSpec = snapshotSpec;
        this.eventBus = eventBus;
        this.workspaceSpec = new WorkspaceSpec();
        this.workspaceSpec.setRoot(options.getWorkspaceRoot());
        this.client = new OpenSandboxSandboxClient(options, eventBus);
        // 每个会话一份沙箱状态与快照；同一 sessionId 跨请求恢复工作区。
        this.isolationScope(io.agentscope.harness.agent.IsolationScope.SESSION);
    }

    public OpenSandboxFilesystemSpec client(SandboxClient<?> client) {
        this.client = client != null ? client : this.client;
        return this;
    }

    @Override
    public OpenSandboxFilesystemSpec snapshotSpec(SandboxSnapshotSpec snapshotSpec) {
        this.snapshotSpec = snapshotSpec;
        return this;
    }

    public OpenSandboxFilesystemSpec workspaceSpec(WorkspaceSpec workspaceSpec) {
        this.workspaceSpec = workspaceSpec;
        return this;
    }

    public OpenSandboxFilesystemSpec workspaceRoot(String workspaceRoot) {
        this.options.setWorkspaceRoot(workspaceRoot);
        this.workspaceSpec.setRoot(workspaceRoot);
        return this;
    }

    public OpenSandboxClientOptions options() {
        return options;
    }

    @Override
    protected SandboxClient<?> createClient() {
        return client != null ? client : options.createClient();
    }

    @Override
    protected SandboxClientOptions clientOptions() {
        return options;
    }

    @Override
    protected SandboxSnapshotSpec snapshotSpec() {
        return snapshotSpec;
    }

    @Override
    protected WorkspaceSpec workspaceSpec() {
        return workspaceSpec;
    }
}
