package com.example.sandboxagent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * sandbox-agent.* 配置。
 *
 * <p>带 @DefaultValue 兜底: 删掉配置项时行为可预期（端口/目录/镜像都有确定值），而不是启动期
 * NPE 或把空串当 domain。所有字段都能用环境变量覆盖（见 application.yml）。
 *
 * @param backend opensandbox(默认) 或 local(宿主机 shell, 仅作无隔离对照, 不要对公网开放)
 * @param stateDir AgentState 落盘目录, 同时承载 sandbox 恢复状态
 * @param workspaceDir 宿主机 workspace; 启动时把 AGENTS.md 投影进沙箱
 * @param snapshotDir sandbox 工作区 tar 快照目录(AgentScope 的 LocalSnapshotSpec)
 * @param opensandboxDomain OpenSandbox server 的 host:port, 可带 http(s) scheme
 * @param opensandboxTimeoutSeconds 沙箱 TTL, 进程崩溃时由服务端兜底回收
 * @param requestTimeoutSeconds OpenSandbox SDK 单次 HTTP 请求超时; 必须覆盖长命令
 */
@ConfigurationProperties(prefix = "sandbox-agent")
public record SandboxAgentProperties(
        @DefaultValue("12") int maxInters,
        @DefaultValue("3") int maxRetries,
        @DefaultValue("./data/state") String stateDir,
        @DefaultValue("./data/workspace") String workspaceDir,
        @DefaultValue("./data/snapshots") String snapshotDir,
        @DefaultValue("opensandbox") String backend,
        @DefaultValue("12") int eventBufferSize,
        @DefaultValue("127.0.0.1:8091") String opensandboxDomain,
        @DefaultValue("http") String opensandboxProtocol,
        @DefaultValue("") String opensandboxApiKey,
        @DefaultValue("python:3.12") String opensandboxImage,
        @DefaultValue("/workspace") String opensandboxWorkspaceRoot,
        @DefaultValue("600") int opensandboxTimeoutSeconds,
        @DefaultValue("300") int requestTimeoutSeconds,
        @DefaultValue("1") String opensandboxCpu,
        @DefaultValue("2Gi") String opensandboxMemory,
        @DefaultValue("false") boolean opensandboxTracingEnabled,
        @DefaultValue("") String sysPrompt) {

    /** 只有显式写 local 才走无隔离的宿主机 shell 对照模式。 */
    public boolean opensandboxBackend() {
        return !"local".equalsIgnoreCase(backend == null ? "" : backend.trim());
    }
}
