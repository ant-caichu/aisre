package com.example.plact.config;

import com.example.plact.tools.DemoBusinessTools;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.Model;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.JsonFileAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import java.nio.file.Path;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 两个角色的 ReActAgent:
 *
 * <ul>
 *   <li><b>planner</b>: 无工具(空 Toolkit)、maxIters=1, 只负责把目标变成 JSON 计划;
 *   <li><b>executor</b>: 挂业务工具, 每个步骤一次运行(步内是微型 ReAct)。
 * </ul>
 *
 * <p>二者的会话都落在同一个 stateStore, 槽位天然错开: planner 用 {@code <planId>-planner},
 * executor 用 {@code <planId>}——executor 单会话贯穿所有步骤, 前面步骤的观察结果自动进入
 * 后续步骤的上下文, 这正是 Plan-and-Execute 里"执行记忆"的来源。
 *
 * <p>与 react-agent 相同的边界: 串行门与文件 store 均为单实例语义, 多副本需换 store。
 */
@Configuration
@EnableConfigurationProperties(PlactProperties.class)
public class PlactConfiguration {

    /** 计划里会出现的工具集; 新模块自持一份 Demo 工具(与 react-agent 有意重复, 见设计文档) */
    @Bean
    public DemoBusinessTools demoBusinessTools() {
        return new DemoBusinessTools();
    }

    @Bean
    public Toolkit executorToolkit(DemoBusinessTools tools) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(tools);
        return toolkit;
    }

    @Bean
    public ObjectMapper plactJsonMapper() {
        return new ObjectMapper();
    }

    @Bean
    public AgentStateStore plactStateStore(PlactProperties props) {
        return new JsonFileAgentStateStore(Path.of(props.stateDir()));
    }

    @Bean
    public ReActAgent plannerAgent(Model model, PlactProperties props, AgentStateStore store) {
        return ReActAgent.builder()
                .name("planner")
                .sysPrompt(props.plannerPrompt())
                .model(model)
                .toolkit(new Toolkit()) // 无工具: 规划阶段不碰任何东西
                .maxIters(1)
                .stateStore(store)
                .build();
    }

    @Bean
    public ReActAgent executorAgent(
            Model model, Toolkit executorToolkit, PlactProperties props, AgentStateStore store) {
        return ReActAgent.builder()
                .name("executor")
                .sysPrompt(props.executorPrompt())
                .model(model)
                .toolkit(executorToolkit)
                .maxIters(props.maxStepInters())
                .stateStore(store)
                .build();
    }
}
