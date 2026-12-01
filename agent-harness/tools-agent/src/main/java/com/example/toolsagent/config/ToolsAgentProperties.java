package com.example.toolsagent.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * tools-agent 的全部配置。
 *
 * <p>{@code tools-agent.mcp.client-url} 为空时，agent 使用内嵌 MCP server 的实际绑定地址；
 * 只有要指向外部 MCP server 时才显式覆盖。
 */
@ConfigurationProperties(prefix = "tools-agent")
public record ToolsAgentProperties(
        Mcp mcp,
        Permission permission,
        String stateDir,
        String orderStoreFile,
        String exportDir,
        int maxIters,
        String sysPrompt) {

    public record Mcp(String serverHost, int serverPort, String endpoint, String clientUrl) {}

    public record Permission(
            String mode, List<String> denyTools, List<String> askTools, List<String> allowTools) {}
}
