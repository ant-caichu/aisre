package com.example.toolsagent.mcp;

import com.example.toolsagent.config.ToolsAgentProperties;
import io.agentscope.core.tool.mcp.McpClientBuilder;
import io.agentscope.core.tool.mcp.McpClientWrapper;
import java.nio.file.Path;
import java.time.Duration;

public final class McpTestFixture implements AutoCloseable {

    private final McpServerRuntime runtime;
    private final McpClientWrapper client;

    private McpTestFixture(McpServerRuntime runtime, McpClientWrapper client) {
        this.runtime = runtime;
        this.client = client;
    }

    public static McpTestFixture start(Path tmp) {
        OrderStore store = new OrderStore(tmp.resolve("orders.json"));
        OrderMcpTools tools = new OrderMcpTools(store, tmp.resolve("exports"));
        McpServerRuntime runtime =
                McpServerRuntime.start(
                        new ToolsAgentProperties.Mcp("127.0.0.1", 0, "/mcp", ""), tools);
        McpClientWrapper client =
                McpClientBuilder.create("test-client")
                        .streamableHttpTransport(runtime.clientUrl())
                        .timeout(Duration.ofSeconds(10))
                        .buildAsync()
                        .block(Duration.ofSeconds(10));
        client.initialize().block(Duration.ofSeconds(10));
        return new McpTestFixture(runtime, client);
    }

    public McpClientWrapper client() {
        return client;
    }

    @Override
    public void close() {
        client.close();
        runtime.close();
    }
}
