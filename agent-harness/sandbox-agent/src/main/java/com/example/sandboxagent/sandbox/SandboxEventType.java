package com.example.sandboxagent.sandbox;

/**
 * 沙箱生命周期/执行事件类型，用于控制台时间线与 SSE 面板。
 *
 * <p>这不是 AgentScope 的 AgentEvent：AgentEvent 讲的是模型循环，这里的类型讲的是
 * “远端容器发生了什么”，两者在页面上分开展示，才能证明工具确实跑在沙箱里。
 */
public enum SandboxEventType {
    /** OpenSandbox server 健康检查结果变化（由状态接口触发，不进入事件流）。 */
    SERVER,
    /** 新建远端沙箱。 */
    SANDBOX_CREATED,
    /** 重连到上一轮仍存活/暂停的远端沙箱。 */
    SANDBOX_CONNECTED,
    /** 持久化状态里的沙箱已不可用，降级为新建 + 从快照恢复工作区。 */
    SANDBOX_RECREATED,
    /** 工作区初始化（mkdir -p workspaceRoot）。 */
    WORKSPACE_SETUP,
    /** 工作区打 tar 快照（AgentScope stop 阶段）。 */
    WORKSPACE_PERSIST,
    /** 从 tar 快照恢复工作区（AgentScope start 阶段）。 */
    WORKSPACE_HYDRATE,
    /** 一条在沙箱内执行的命令（模型工具调用或内部探测）。 */
    EXEC,
    /** 远端沙箱被销毁。 */
    SANDBOX_KILLED,
    /** 沙箱层错误（创建/执行/快照失败）。 */
    ERROR
}
