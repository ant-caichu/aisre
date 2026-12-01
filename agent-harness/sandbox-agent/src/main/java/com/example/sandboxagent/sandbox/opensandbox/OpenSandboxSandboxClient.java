package com.example.sandboxagent.sandbox.opensandbox;

import com.alibaba.opensandbox.sandbox.config.ConnectionConfig;
import com.example.sandboxagent.sandbox.SandboxEventBus;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.jsontype.NamedType;
import io.agentscope.harness.agent.sandbox.Sandbox;
import io.agentscope.harness.agent.sandbox.SandboxClient;
import io.agentscope.harness.agent.sandbox.SandboxErrorCode;
import io.agentscope.harness.agent.sandbox.SandboxException;
import io.agentscope.harness.agent.sandbox.SandboxState;
import io.agentscope.harness.agent.sandbox.WorkspaceSpec;
import io.agentscope.harness.agent.sandbox.json.HarnessSandboxJacksonModule;
import io.agentscope.harness.agent.sandbox.snapshot.SandboxSnapshotSpec;
import java.time.Duration;
import java.util.UUID;

/**
 * AgentScope {@link SandboxClient} 的 OpenSandbox 实现。
 *
 * <p>这是整条链路的“接缝”：
 * <pre>
 * HarnessAgent.Builder.filesystem(OpenSandboxFilesystemSpec)
 *   → SandboxFilesystemSpec.toSandboxContext()
 *   → SandboxManager.acquire() → client.resume(state) / client.create(...)
 *   → SandboxLifecycleMiddleware.start() → OpenSandboxSandbox.start() → 远端容器就绪
 * </pre>
 *
 * <p>状态序列化必须注册 {@link OpenSandboxSandboxState}（type=opensandbox）到 Jackson，
 * 否则下一轮 AgentStateStore 反序列化会失败；这里把它和框架自带的
 * {@link HarnessSandboxJacksonModule}（docker 状态）一起注册。
 */
public class OpenSandboxSandboxClient implements SandboxClient<OpenSandboxClientOptions> {

    private final OpenSandboxClientOptions options;
    private final SandboxEventBus eventBus;
    private final ConnectionConfig connectionConfig;
    private final ObjectMapper objectMapper;

    /** eventBus 可为 null（例如只做单元测试/不关心可观测性时）。 */
    public OpenSandboxSandboxClient(OpenSandboxClientOptions options, SandboxEventBus eventBus) {
        this.options = options;
        this.eventBus = eventBus;
        this.connectionConfig = buildConnectionConfig(options);
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new HarnessSandboxJacksonModule());
        this.objectMapper.registerSubtypes(
                new NamedType(OpenSandboxSandboxState.class, "opensandbox"));
    }

    public ConnectionConfig connectionConfig() {
        return connectionConfig;
    }

    public OpenSandboxClientOptions options() {
        return options;
    }

    @Override
    public Sandbox create(
            WorkspaceSpec workspaceSpec,
            SandboxSnapshotSpec snapshotSpec,
            OpenSandboxClientOptions createOptions) {
        OpenSandboxClientOptions effective = createOptions != null ? createOptions : options;
        String sandboxSessionId = UUID.randomUUID().toString();

        OpenSandboxSandboxState state = new OpenSandboxSandboxState();
        state.setSessionId(sandboxSessionId);
        state.setWorkspaceSpec(workspaceSpec);
        state.setImage(effective.getImage());
        state.setWorkspaceRoot(effective.getWorkspaceRoot());
        state.setTimeoutSeconds(effective.getTimeoutSeconds());
        state.setCpu(effective.getCpu());
        state.setMemory(effective.getMemory());
        state.setWorkspaceRootReady(false);
        if (snapshotSpec != null) {
            state.setSnapshot(snapshotSpec.build(sandboxSessionId));
        }
        return new OpenSandboxSandbox(state, this, eventBus);
    }

    @Override
    public Sandbox resume(SandboxState state) {
        if (!(state instanceof OpenSandboxSandboxState openSandboxState)) {
            throw new SandboxException(
                    SandboxErrorCode.CONFIGURATION_ERROR,
                    "Expected OpenSandboxSandboxState but got: "
                            + (state == null ? "null" : state.getClass().getName()));
        }
        return new OpenSandboxSandbox(openSandboxState, this, eventBus);
    }

    @Override
    public void delete(Sandbox sandbox) {
        // 资源销毁统一由 SandboxLifecycleMiddleware 调用 stop + shutdown 完成；
        // 与 DockerSandboxClient 一致，这里不重复操作远端容器。
    }

    @Override
    public String serializeState(SandboxState state) {
        try {
            return objectMapper.writeValueAsString(state);
        } catch (Exception e) {
            throw new SandboxException(
                    SandboxErrorCode.CONFIGURATION_ERROR,
                    "Failed to serialize OpenSandbox state",
                    e);
        }
    }

    @Override
    public SandboxState deserializeState(String json) {
        try {
            return objectMapper.readValue(json, SandboxState.class);
        } catch (Exception e) {
            throw new SandboxException(
                    SandboxErrorCode.CONFIGURATION_ERROR,
                    "Failed to deserialize OpenSandbox state",
                    e);
        }
    }

    private static ConnectionConfig buildConnectionConfig(OpenSandboxClientOptions options) {
        ConnectionConfig.Builder builder =
                ConnectionConfig.builder()
                        .domain(options.getDomain())
                        .protocol(options.getProtocol())
                        .requestTimeout(Duration.ofSeconds(Math.max(30, options.getRequestTimeoutSeconds())))
                        // 只关 SDK 自身的 create latency 指标，不影响 OTel trace 透传
                        .disableMetrics(true)
                        // 只注入 traceparent/tracestate，不产生 client span；server 尚未消费也无副作用
                        .enableTracing(options.isTracingEnabled());
        if (options.getApiKey() != null && !options.getApiKey().isBlank()) {
            builder.apiKey(options.getApiKey());
        }
        return builder.build();
    }
}
