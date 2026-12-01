package com.example.sandboxagent.sandbox.opensandbox;

import io.agentscope.harness.agent.sandbox.SandboxClient;
import io.agentscope.harness.agent.sandbox.SandboxClientOptions;

/**
 * OpenSandbox 后端的创建参数。
 *
 * <p>它是 AgentScope {@link SandboxClientOptions} 的实现，HarnessAgent 只依赖这个抽象：
 * 启动时拿 {@link #getWorkspaceRoot()} 给 shell 路径策略用，创建时把 options 原样传给
 * {@link OpenSandboxSandboxClient#create}。
 *
 * <p>连接信息（domain/protocol/apiKey）只属于当前部署，不会写进持久化的 SandboxState；
 * 镜像/TTL/资源规格会写进 state，保证下一轮重建容器时参数一致。
 */
public class OpenSandboxClientOptions extends SandboxClientOptions {

    private String domain;
    private String protocol;
    private String apiKey;
    private String image;
    private String workspaceRoot;
    private int timeoutSeconds;
    private int requestTimeoutSeconds;
    private String cpu;
    private String memory;
    /** 是否让 SDK 在 HTTP 请求上注入 W3C traceparent（不产生 span）。 */
    private boolean tracingEnabled = false;

    public OpenSandboxClientOptions() {
        this(
                "127.0.0.1:8091",
                "http",
                "",
                "python:3.12",
                "/workspace",
                600,
                300,
                "1",
                "2Gi");
    }

    public OpenSandboxClientOptions(
            String domain,
            String protocol,
            String apiKey,
            String image,
            String workspaceRoot,
            int timeoutSeconds,
            int requestTimeoutSeconds,
            String cpu,
            String memory) {
        this.domain = domain;
        this.protocol = protocol;
        this.apiKey = apiKey;
        this.image = image;
        this.workspaceRoot = workspaceRoot;
        this.timeoutSeconds = timeoutSeconds;
        this.requestTimeoutSeconds = requestTimeoutSeconds;
        this.cpu = cpu;
        this.memory = memory;
    }

    @Override
    public String getType() {
        return "opensandbox";
    }

    /**
     * HarnessAgent 在未显式 setClient 时使用；显式构造的 client 会携带事件总线。
     */
    @Override
    public SandboxClient<OpenSandboxClientOptions> createClient() {
        return new OpenSandboxSandboxClient(this, null);
    }

    @Override
    public String getWorkspaceRoot() {
        return workspaceRoot;
    }

    public String getDomain() {
        return domain;
    }

    public OpenSandboxClientOptions setDomain(String domain) {
        this.domain = domain;
        return this;
    }

    public String getProtocol() {
        return protocol;
    }

    public OpenSandboxClientOptions setProtocol(String protocol) {
        this.protocol = protocol;
        return this;
    }

    public String getApiKey() {
        return apiKey;
    }

    public OpenSandboxClientOptions setApiKey(String apiKey) {
        this.apiKey = apiKey;
        return this;
    }

    public String getImage() {
        return image;
    }

    public OpenSandboxClientOptions setImage(String image) {
        this.image = image;
        return this;
    }

    public OpenSandboxClientOptions setWorkspaceRoot(String workspaceRoot) {
        this.workspaceRoot = workspaceRoot;
        return this;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public OpenSandboxClientOptions setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
        return this;
    }

    public int getRequestTimeoutSeconds() {
        return requestTimeoutSeconds;
    }

    public OpenSandboxClientOptions setRequestTimeoutSeconds(int requestTimeoutSeconds) {
        this.requestTimeoutSeconds = requestTimeoutSeconds;
        return this;
    }

    public String getCpu() {
        return cpu;
    }

    public OpenSandboxClientOptions setCpu(String cpu) {
        this.cpu = cpu;
        return this;
    }

    public String getMemory() {
        return memory;
    }

    public OpenSandboxClientOptions setMemory(String memory) {
        this.memory = memory;
        return this;
    }

    public boolean isTracingEnabled() {
        return tracingEnabled;
    }

    public OpenSandboxClientOptions setTracingEnabled(boolean tracingEnabled) {
        this.tracingEnabled = tracingEnabled;
        return this;
    }
}
