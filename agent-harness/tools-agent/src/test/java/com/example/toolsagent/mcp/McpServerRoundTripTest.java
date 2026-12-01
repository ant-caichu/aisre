package com.example.toolsagent.mcp;

import static org.junit.jupiter.api.Assertions.*;

import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class McpServerRoundTripTest {

    @TempDir Path tmp;

    @Test
    void exposesSixAnnotatedToolsAndCallsThem() {
        try (McpTestFixture fixture = McpTestFixture.start(tmp)) {
            var tools = fixture.client().listTools().block(Duration.ofSeconds(10));
            Map<String, McpSchema.Tool> byName =
                    tools.stream().collect(Collectors.toMap(McpSchema.Tool::name, Function.identity()));

            assertEquals(
                    Set.of(
                            "list_orders",
                            "get_order",
                            "get_customer_profile",
                            "refund_order",
                            "delete_order",
                            "export_orders"),
                    byName.keySet());
            assertTrue(byName.get("list_orders").annotations().readOnlyHint());
            assertTrue(byName.get("get_customer_profile").annotations().readOnlyHint());
            assertFalse(byName.get("refund_order").annotations().readOnlyHint());
            assertFalse(byName.get("delete_order").annotations().readOnlyHint());
            assertFalse(byName.get("export_orders").annotations().readOnlyHint());

            var listed = fixture.client().callTool("list_orders", Map.of()).block(Duration.ofSeconds(10));
            assertEquals(Boolean.FALSE, listed.isError());
            assertTrue(text(listed).contains("SO-9001"));

            var refunded =
                    fixture.client()
                            .callTool(
                                    "refund_order",
                                    Map.of("order_no", "SO-9001", "reason", "duplicate"))
                            .block(Duration.ofSeconds(10));
            assertEquals(Boolean.FALSE, refunded.isError());
            assertTrue(text(refunded).contains("REFUNDED"));
        }
    }

    private static String text(McpSchema.CallToolResult result) {
        return result.content().stream()
                .filter(TextContent.class::isInstance)
                .map(TextContent.class::cast)
                .map(TextContent::text)
                .collect(Collectors.joining("\n"));
    }
}
