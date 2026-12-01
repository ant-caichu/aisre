package com.example.toolsagent.agent;

import com.example.toolsagent.config.PermissionPolicyFactory;
import com.example.toolsagent.config.ToolsAgentProperties;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.Model;
import io.agentscope.core.state.JsonFileAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.mcp.McpClientBuilder;
import io.agentscope.core.tool.mcp.McpClientWrapper;
import java.nio.file.Path;
import java.time.Duration;

/**
 * 可独立测试的 agent 装配：MCP 客户端连接、Toolkit 注册、ReActAgent 构建。
 *
 * <p>Spring 配置只是把这三个方法包成 bean；测试直接调用即可，不需要启动完整上下文。
 */
public final class AgentFactory {

    private AgentFactory() {}

    public static McpClientWrapper connect(String clientUrl) {
        return McpClientBuilder.create("orders-mcp")
                .streamableHttpTransport(clientUrl)
                .timeout(Duration.ofSeconds(20))
                .buildAsync()
                .block(Duration.ofSeconds(20));
    }

    public static Toolkit buildToolkit(McpClientWrapper client) {
        Toolkit toolkit = new Toolkit();
        toolkit.registration().mcpClient(client).apply();
        return toolkit;
    }

    public static ReActAgent buildAgent(
            Model model, Toolkit toolkit, ToolsAgentProperties props) {
        return ReActAgent.builder()
                .name("tools-agent")
                .sysPrompt(props.sysPrompt())
                .model(model)
                .toolkit(toolkit)
                .maxIters(props.maxIters())
                .permissionContext(PermissionPolicyFactory.create(props.permission()))
                .stateStore(new JsonFileAgentStateStore(Path.of(props.stateDir())))
                .build();
    }
}
