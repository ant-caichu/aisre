package com.example.toolsagent.policy;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.toolsagent.agent.AgentFactory;
import com.example.toolsagent.chat.PendingConfirmRegistry;
import com.example.toolsagent.config.ToolsAgentProperties;
import com.example.toolsagent.mcp.McpTestFixture;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.ToolCallState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.Model;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.tool.Toolkit;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class PolicyServiceTest {

    @TempDir Path tmp;

    private static final ToolsAgentProperties.Permission PERMISSION =
            new ToolsAgentProperties.Permission(
                    "DEFAULT",
                    List.of("delete_order"),
                    List.of("get_customer_profile"),
                    List.of("export_orders"));

    @Test
    void snapshotCheckAndModeSwitching() {
        try (McpTestFixture fixture = McpTestFixture.start(tmp)) {
            Toolkit toolkit = AgentFactory.buildToolkit(fixture.client());
            ReActAgent agent = AgentFactory.buildAgent(mock(Model.class), toolkit, props());
            PendingConfirmRegistry pending = new PendingConfirmRegistry();
            PolicyService service = new PolicyService(agent, toolkit, pending);

            Map<String, Object> snap = service.snapshot("demo-user", "s1");
            assertEquals("DEFAULT", snap.get("mode"));
            assertEquals(6, ((List<?>) snap.get("tools")).size());

            assertEquals(
                    "DENY", service.check("demo-user", "s1", "delete_order", Map.of()).get("behavior"));
            assertEquals(
                    "ASK", service.check("demo-user", "s1", "refund_order", Map.of()).get("behavior"));
            assertEquals(
                    "ALLOW", service.check("demo-user", "s1", "list_orders", Map.of()).get("behavior"));

            service.switchMode("demo-user", "s1", "explore");
            assertEquals(PermissionMode.EXPLORE, agent.getPermissionMode("demo-user", "s1"));
            assertEquals(
                    "DENY", service.check("demo-user", "s1", "refund_order", Map.of()).get("behavior"));

            ToolUseBlock refundCall =
                    ToolUseBlock.builder().id("c1").name("refund_order").input(Map.of()).build();
            pending.put("demo-user", "s1", "r1", List.of(refundCall));

            ResponseStatusException conflict =
                    assertThrows(
                            ResponseStatusException.class,
                            () -> service.switchMode("demo-user", "s1", "bypass"));
            assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        }
    }

    @Test
    void snapshotExposesAskingCallsRecoveredFromState() {
        try (McpTestFixture fixture = McpTestFixture.start(tmp)) {
            Toolkit toolkit = AgentFactory.buildToolkit(fixture.client());
            ReActAgent agent = mock(ReActAgent.class);
            ToolUseBlock asking =
                    ToolUseBlock.builder()
                            .id("c1")
                            .name("refund_order")
                            .input(Map.of("order_no", "SO-9001"))
                            .build()
                            .withState(ToolCallState.ASKING);
            when(agent.getAgentState("demo-user", "s1"))
                    .thenReturn(
                            io.agentscope.core.state.AgentState.builder()
                                    .permissionContext(
                                            com.example.toolsagent.config.PermissionPolicyFactory
                                                    .create(PERMISSION))
                                    .context(List.of(new AssistantMessage(asking)))
                                    .build());

            PolicyService service =
                    new PolicyService(agent, toolkit, new PendingConfirmRegistry());

            Map<String, Object> snap = service.snapshot("demo-user", "s1");
            assertEquals(1, snap.get("pendingConfirm"));
            List<?> calls = (List<?>) snap.get("pendingToolCalls");
            assertEquals(1, calls.size());
            assertEquals("c1", ((Map<?, ?>) calls.get(0)).get("id"));
        }
    }

    private ToolsAgentProperties props() {
        return new ToolsAgentProperties(
                new ToolsAgentProperties.Mcp("127.0.0.1", 0, "/mcp", ""),
                PERMISSION,
                tmp.resolve("state").toString(),
                tmp.resolve("orders.json").toString(),
                tmp.resolve("exports").toString(),
                8,
                "test prompt");
    }
}
