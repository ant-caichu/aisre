package com.example.reactagent.config;

import com.example.reactagent.middleware.ReactLoopTraceMiddleware;
import com.example.reactagent.tools.DemoBusinessTools;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.Model;
import io.agentscope.core.state.JsonFileAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import java.nio.file.Path;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 手工装配 ReActAgent(starter 的 agentscope.agent.enabled=false 时由这里接管)。
 *
 * <p>单例即可: AgentScope 2.0 的 ReActAgent 线程安全, 同一 (userId, sessionId) 槽位的调用
 * 由框架自动串行, 不同会话并发执行。会话历史存于 AgentState, 由 JsonFileAgentStateStore
 * 按槽位落盘到 state-dir, 进程重启后同 sessionId 继续对话不丢记忆。
 *
 * <p><b>边界: 串行门是单 JVM 实例内的</b>。多副本共享同一 state-dir 时 JsonFileAgentStateStore
 * 无版本控制(ConflictPolicy 默认 OVERWRITE, 后写覆盖先写), 会丢会话历史——多副本部署需换
 * 版本化/带锁的 AgentStateStore(Redis/MySQL 扩展)或按实例隔离目录。
 */
@Configuration
@EnableConfigurationProperties(ReactAgentProperties.class)
public class AgentConfiguration {

    @Bean
    public DemoBusinessTools demoBusinessTools() {
        return new DemoBusinessTools();
    }

    /**
     * SSE 事件序列化用 ObjectMapper (fasterxml Jackson 2)。
     * Boot 4 自动装配的是 Jackson 3 (tools.jackson), 与 agentscope 依赖的 Jackson 2 并存,
     * 这里显式声明一个类型明确的 bean 供 ChatService 注入。
     */
    @Bean
    public com.fasterxml.jackson.databind.ObjectMapper loopEventJsonMapper() {
        return new com.fasterxml.jackson.databind.ObjectMapper();
    }

    /**
     * 业务工具注册点: 新增工具 = 新建一个带 @Tool 方法的类 + 在这里 registerTool 一行。
     *
     * <p>注意语义(Toolkit.copy 源码): build() 时只拷贝<b>注册表结构</b>, 工具实例按引用共享;
     * build 之后再改这个 Toolkit bean 对 agent 不可见。工具类本身须无状态(线程共享)。
     */
    @Bean
    public Toolkit toolkit(DemoBusinessTools demoBusinessTools) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(demoBusinessTools);
        return toolkit;
    }

    @Bean
    public ReActAgent reactAgent(Model model, Toolkit toolkit, ReactAgentProperties props) {
        return ReActAgent.builder()
                .name("react-demo-agent")
                .sysPrompt(props.sysPrompt())
                // DashScopeChatModel bean 由 agentscope-dashscope-spring-boot-starter 自动装配
                .model(model)
                .toolkit(toolkit)
                .maxIters(props.maxInters())
                .stateStore(new JsonFileAgentStateStore(Path.of(props.stateDir())))
                // 2.0 的切面机制(旧 Hook 已废弃): 服务端日志里的人类可读 loop 轨迹
                .middleware(new ReactLoopTraceMiddleware())
                .build();
    }
}
