package com.example.toolsagent.mcp;

import static org.junit.jupiter.api.Assertions.*;

import com.example.toolsagent.agent.AgentFactory;
import com.example.toolsagent.config.PermissionPolicyFactory;
import com.example.toolsagent.config.ToolsAgentProperties;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionEngine;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.Toolkit;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class McpPermissionMatrixIntegrationTest {

    @TempDir Path tmp;

    private static final Map<String, Map<PermissionMode, PermissionBehavior>> EXPECTED =
            Map.of(
                    "list_orders", all(PermissionBehavior.ALLOW),
                    "get_order", all(PermissionBehavior.ALLOW),
                    "get_customer_profile", all(PermissionBehavior.ASK),
                    "refund_order",
                            Map.of(
                                    PermissionMode.DEFAULT, PermissionBehavior.ASK,
                                    PermissionMode.EXPLORE, PermissionBehavior.DENY,
                                    PermissionMode.ACCEPT_EDITS, PermissionBehavior.ASK,
                                    PermissionMode.DONT_ASK, PermissionBehavior.DENY,
                                    PermissionMode.BYPASS, PermissionBehavior.ALLOW),
                    "delete_order", all(PermissionBehavior.DENY),
                    "export_orders",
                            Map.of(
                                    PermissionMode.DEFAULT, PermissionBehavior.ALLOW,
                                    PermissionMode.EXPLORE, PermissionBehavior.DENY,
                                    PermissionMode.ACCEPT_EDITS, PermissionBehavior.ALLOW,
                                    PermissionMode.DONT_ASK, PermissionBehavior.ALLOW,
                                    PermissionMode.BYPASS, PermissionBehavior.ALLOW));

    private static Map<PermissionMode, PermissionBehavior> all(PermissionBehavior behavior) {
        return java.util.Arrays.stream(PermissionMode.values())
                .collect(java.util.stream.Collectors.toMap(m -> m, m -> behavior));
    }

    @Test
    void matrixMatchesSpecForEveryMode() {
        try (McpTestFixture fixture = McpTestFixture.start(tmp)) {
            Toolkit toolkit = AgentFactory.buildToolkit(fixture.client());
            PermissionContextState base = PermissionPolicyFactory.create(PERMISSION);

            for (String toolName : EXPECTED.keySet()) {
                ToolBase tool = (ToolBase) toolkit.getTool(toolName);
                for (var entry : EXPECTED.get(toolName).entrySet()) {
                    PermissionEngine engine = new PermissionEngine(base.withMode(entry.getKey()));
                    PermissionBehavior actual =
                            engine.checkPermission(tool, Map.of()).block().getBehavior();
                    assertEquals(entry.getValue(), actual, toolName + " in " + entry.getKey());
                }
            }
            assertEquals(6, toolkit.getToolNames().size());
            assertTrue(toolkit.getTool("list_orders").isReadOnly());
            assertFalse(toolkit.getTool("refund_order").isReadOnly());
        }
    }

    private static final ToolsAgentProperties.Permission PERMISSION =
            new ToolsAgentProperties.Permission(
                    "DEFAULT",
                    List.of("delete_order"),
                    List.of("get_customer_profile"),
                    List.of("export_orders"));
}
