package com.example.toolsagent.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServerFeatures.AsyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import reactor.core.publisher.Mono;

/**
 * 演示用 MCP 工具集：真实 MCP server 上暴露 6 个订单/客户工具。
 *
 * <p>readOnly / destructive 是给 AgentScope 看的 MCP {@code annotations}：
 * {@code McpTool} 只根据 {@code readOnlyHint} 决定是否自动放行。
 */
public final class OrderMcpTools {

    private static final String STATUS_ENUM =
            "\"type\":\"string\",\"enum\":[\"PAID\",\"SHIPPED\",\"DELIVERED\",\"PENDING\",\"REFUNDED\"]";

    private final OrderStore store;
    private final Path exportDir;
    private final ObjectMapper json = new ObjectMapper();
    private final McpJsonMapper jsonMapper = new JacksonMcpJsonMapper(json);

    public OrderMcpTools(OrderStore store, Path exportDir) {
        this.store = store;
        this.exportDir = exportDir;
    }

    public List<AsyncToolSpecification> specifications() {
        return List.of(
                spec(
                        "list_orders",
                        "列出订单，可按客户或状态过滤。只读查询，不修改任何数据。",
                        """
                        {"type":"object","properties":{
                          "customer_id":{"type":"string","description":"客户编号，如 C001"},
                          "status":{%s,"description":"订单状态"}
                        },"required":[],"additionalProperties":false}
                        """
                                .formatted(STATUS_ENUM),
                        true,
                        false,
                        args -> store.listOrders(str(args, "customer_id"), str(args, "status"))),
                spec(
                        "get_order",
                        "按订单号查询单个订单详情。只读查询。",
                        """
                        {"type":"object","properties":{
                          "order_no":{"type":"string","description":"订单号，如 SO-9001"}
                        },"required":["order_no"],"additionalProperties":false}
                        """,
                        true,
                        false,
                        args -> store.getOrder(required(args, "order_no"))),
                spec(
                        "get_customer_profile",
                        "查询客户资料（姓名、手机号、地址）。含个人隐私，只读但敏感。",
                        """
                        {"type":"object","properties":{
                          "customer_id":{"type":"string","description":"客户编号，如 C001"}
                        },"required":["customer_id"],"additionalProperties":false}
                        """,
                        true,
                        false,
                        args -> store.getCustomerProfile(required(args, "customer_id"))),
                spec(
                        "refund_order",
                        "给订单发起退款，会把订单状态改为 REFUNDED。写操作，只应在用户明确要求时调用。",
                        """
                        {"type":"object","properties":{
                          "order_no":{"type":"string","description":"订单号，如 SO-9001"},
                          "amount":{"type":"number","description":"退款金额，缺省为订单金额"},
                          "reason":{"type":"string","description":"退款原因"}
                        },"required":["order_no"],"additionalProperties":false}
                        """,
                        false,
                        true,
                        args ->
                                store.refund(
                                        required(args, "order_no"),
                                        number(args, "amount"),
                                        str(args, "reason"))),
                spec(
                        "delete_order",
                        "永久删除订单。破坏性写操作，删除后不可恢复。",
                        """
                        {"type":"object","properties":{
                          "order_no":{"type":"string","description":"订单号，如 SO-9002"}
                        },"required":["order_no"],"additionalProperties":false}
                        """,
                        false,
                        true,
                        args -> store.delete(required(args, "order_no"))),
                spec(
                        "export_orders",
                        "把订单导出为 JSON 文件并返回文件路径。会写磁盘文件，属于写操作。",
                        """
                        {"type":"object","properties":{
                          "status":{%s,"description":"只导出指定状态；缺省导出全部"}
                        },"required":[],"additionalProperties":false}
                        """
                                .formatted(STATUS_ENUM),
                        false,
                        false,
                        args -> store.export(str(args, "status"), exportDir)));
    }

    private AsyncToolSpecification spec(
            String name,
            String description,
            String schemaJson,
            boolean readOnly,
            boolean destructive,
            Function<Map<String, Object>, Object> handler) {
        return AsyncToolSpecification.builder()
                .tool(
                        McpSchema.Tool.builder()
                                .name(name)
                                .description(description)
                                .inputSchema(jsonMapper, schemaJson)
                                .annotations(
                                        new McpSchema.ToolAnnotations(
                                                name, readOnly, destructive, false, false, false))
                                .build())
                .callHandler(
                        (exchange, request) ->
                                Mono.fromCallable(
                                        () -> {
                                            Map<String, Object> args =
                                                    request.arguments() == null
                                                            ? Map.of()
                                                            : request.arguments();
                                            try {
                                                Object value = handler.apply(args);
                                                return McpSchema.CallToolResult.builder()
                                                        .textContent(
                                                                List.of(
                                                                        json
                                                                                .writerWithDefaultPrettyPrinter()
                                                                                .writeValueAsString(
                                                                                        value)))
                                                        .build();
                                            } catch (RuntimeException e) {
                                                return McpSchema.CallToolResult.builder()
                                                        .textContent(List.of(String.valueOf(e.getMessage())))
                                                        .isError(true)
                                                        .build();
                                            } catch (Exception e) {
                                                return McpSchema.CallToolResult.builder()
                                                        .textContent(List.of(String.valueOf(e.getMessage())))
                                                        .isError(true)
                                                        .build();
                                            }
                                        }))
                .build();
    }

    private static String str(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static String required(Map<String, Object> args, String key) {
        String value = str(args, key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("missing required argument: " + key);
        }
        return value;
    }

    private static Double number(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) {
            return null;
        }
        return value instanceof Number n ? n.doubleValue() : Double.valueOf(String.valueOf(value));
    }
}
