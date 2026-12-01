package com.example.sandboxagent.sandbox.opensandbox;

import io.agentscope.harness.agent.sandbox.SandboxState;

/**
 * OpenSandbox 后端的可序列化状态。
 *
 * <p>AgentScope 在每次 agent call 结束时把 SandboxState 写进 AgentStateStore，下一轮
 * 先 resume 再 start。这里保存“重建远端沙箱所需的最小信息”：
 * <ul>
 *   <li>{@code sandboxId} — 上一轮远端沙箱 ID；仍存活则重连，已销毁则重建；</li>
 *   <li>{@code image / workspaceRoot / timeoutSeconds / cpu / memory} — 重建参数；</li>
 *   <li>父类的 {@code snapshot} — 工作区 tar 快照，跨轮恢复文件。</li>
 * </ul>
 *
 * <p>连接信息（domain/protocol/apiKey）不落盘：它属于部署配置，换环境时不应被旧状态带回。
 */
public class OpenSandboxSandboxState extends SandboxState {

    private String sandboxId;
    private String image;
    private String workspaceRoot = "/workspace";
    private int timeoutSeconds = 600;
    private String cpu = "1";
    private String memory = "2Gi";

    public String getSandboxId() {
        return sandboxId;
    }

    public void setSandboxId(String sandboxId) {
        this.sandboxId = sandboxId;
    }

    public String getImage() {
        return image;
    }

    public void setImage(String image) {
        this.image = image;
    }

    public String getWorkspaceRoot() {
        return workspaceRoot;
    }

    public void setWorkspaceRoot(String workspaceRoot) {
        this.workspaceRoot = workspaceRoot;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public String getCpu() {
        return cpu;
    }

    public void setCpu(String cpu) {
        this.cpu = cpu;
    }

    public String getMemory() {
        return memory;
    }

    public void setMemory(String memory) {
        this.memory = memory;
    }
}
