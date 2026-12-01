package com.example.toolsagent.config;

import com.example.toolsagent.agent.AgentFactory;
import com.example.toolsagent.mcp.McpServerRuntime;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.mcp.McpClientWrapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Agent 侧装配：MCP 客户端（连 8891）→ Toolkit → ReActAgent。 */
@Configuration
public class AgentConfiguration {

    @Bean(destroyMethod = "close")
    public McpClientWrapper ordersMcpClient(McpServerRuntime runtime, ToolsAgentProperties props) {
        String configured = props.mcp().clientUrl();
        String url =
                configured == null || configured.isBlank() ? runtime.clientUrl() : configured;
        return AgentFactory.connect(url);
    }

    @Bean
    public Toolkit ordersToolkit(McpClientWrapper client) {
        return AgentFactory.buildToolkit(client);
    }

    @Bean
    public com.fasterxml.jackson.databind.ObjectMapper toolsAgentJsonMapper() {
        return new com.fasterxml.jackson.databind.ObjectMapper();
    }

    @Bean
    public ReActAgent toolsAgent(Model model, Toolkit toolkit, ToolsAgentProperties props) {
        return AgentFactory.buildAgent(model, toolkit, props);
    }
}
