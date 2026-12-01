package com.example.toolsagent.mcp;

import com.example.toolsagent.config.ToolsAgentProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpAsyncServer;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.transport.WebFluxStreamableServerTransportProvider;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.server.reactive.ReactorHttpHandlerAdapter;
import org.springframework.web.reactive.function.server.HandlerStrategies;
import org.springframework.web.reactive.function.server.RouterFunctions;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

/**
 * 内嵌 MCP server 的生命周期：绑定独立 Netty 端口，关闭时先停 HTTP 再优雅关 MCP。
 *
 * <p>端口传 0 时由系统分配，{@link #boundPort()} 返回实际端口，测试与主应用都据此拼 client URL。
 */
public final class McpServerRuntime implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(McpServerRuntime.class);

    private final String host;
    private final String endpoint;
    private final McpAsyncServer server;
    private final DisposableServer boundServer;

    private McpServerRuntime(
            String host, String endpoint, McpAsyncServer server, DisposableServer boundServer) {
        this.host = host;
        this.endpoint = endpoint;
        this.server = server;
        this.boundServer = boundServer;
    }

    public static McpServerRuntime start(ToolsAgentProperties.Mcp props, OrderMcpTools tools) {
        ObjectMapper json = new ObjectMapper();
        McpJsonMapper mapper = new JacksonMcpJsonMapper(json);

        WebFluxStreamableServerTransportProvider provider =
                WebFluxStreamableServerTransportProvider.builder()
                        .jsonMapper(mapper)
                        .messageEndpoint(props.endpoint())
                        .build();

        McpAsyncServer server =
                McpServer.async(provider)
                        .serverInfo("tools-agent-mcp", "0.1.0")
                        .tools(tools.specifications())
                        .build();

        var handler =
                RouterFunctions.toHttpHandler(
                        provider.getRouterFunction(), HandlerStrategies.withDefaults());
        var adapter = new ReactorHttpHandlerAdapter(handler);
        DisposableServer boundServer =
                HttpServer.create()
                        .host(props.serverHost())
                        .port(props.serverPort())
                        .handle(adapter)
                        .bindNow();

        log.info(
                "MCP server listening on {}:{} (endpoint {})",
                props.serverHost(),
                boundServer.port(),
                props.endpoint());
        return new McpServerRuntime(props.serverHost(), props.endpoint(), server, boundServer);
    }

    public int boundPort() {
        return boundServer.port();
    }

    public String clientUrl() {
        return "http://" + host + ":" + boundPort() + endpoint;
    }

    @Override
    public void close() {
        try {
            boundServer.disposeNow();
        } catch (RuntimeException e) {
            log.warn("failed to dispose MCP HTTP server", e);
        }
        try {
            server.closeGracefully().block(Duration.ofSeconds(2));
        } catch (RuntimeException e) {
            log.warn("failed to close MCP server gracefully", e);
        }
    }
}
