package com.example.toolsagent.config;

import com.example.toolsagent.mcp.McpServerRuntime;
import com.example.toolsagent.mcp.OrderMcpTools;
import com.example.toolsagent.mcp.OrderStore;
import java.nio.file.Path;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 内嵌 MCP server 的 Spring 装配：先建 OrderStore，再启动绑定端口的 runtime。 */
@Configuration
public class McpServerConfiguration {

    @Bean
    public OrderStore orderStore(ToolsAgentProperties props) {
        return new OrderStore(Path.of(props.orderStoreFile()));
    }

    @Bean(destroyMethod = "close")
    public McpServerRuntime mcpServerRuntime(ToolsAgentProperties props, OrderStore store) {
        return McpServerRuntime.start(
                props.mcp(), new OrderMcpTools(store, Path.of(props.exportDir())));
    }
}
