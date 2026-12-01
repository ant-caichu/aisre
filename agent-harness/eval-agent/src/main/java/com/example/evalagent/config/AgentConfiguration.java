package com.example.evalagent.config;

import com.example.evalagent.tools.EvalBizTools;
import com.example.evalagent.tools.SearchKnowledgeTool;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tracing.OtelTracingMiddleware;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 演示 Agent 手工装配(agentscope.agent.enabled=false, 同存量模块套路)。
 *
 * <p>内建 {@link OtelTracingMiddleware} 创建 invoke_agent/chat/execute_tool span；
 * 本模块不再挂评测补充中间件。
 *
 * <p>不带 stateStore：聊天演示每次请求独立，不需要跨进程记忆。
 * Model bean 由 agentscope-dashscope-spring-boot-starter 自动装配。
 */
@Configuration
@EnableConfigurationProperties(EvalProperties.class)
public class AgentConfiguration {

    @Bean
    public SearchKnowledgeTool searchKnowledgeTool() {
        return new SearchKnowledgeTool();
    }

    @Bean
    public EvalBizTools evalBizTools() {
        return new EvalBizTools();
    }

    @Bean
    public Toolkit toolkit(SearchKnowledgeTool searchKnowledgeTool, EvalBizTools evalBizTools) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(searchKnowledgeTool);
        toolkit.registerTool(evalBizTools);
        return toolkit;
    }

    @Bean
    public ReActAgent evalAgent(Model model, Toolkit toolkit, EvalProperties props) {
        return ReActAgent.builder()
                .name("evalu-demo-agent")
                .sysPrompt(props.sysPrompt())
                .model(model)
                .toolkit(toolkit)
                .maxIters(props.maxIters())
                .middlewares(List.of(new OtelTracingMiddleware()))
                .build();
    }
}
