package com.example.toolsagent.chat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.toolsagent.config.PermissionPolicyFactory;
import com.example.toolsagent.config.ToolsAgentProperties;
import com.example.toolsagent.mcp.OrderStore;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.state.AgentState;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

class DemoResetServiceTest {

    private static final String USER = "demo-user";
    private static final String SESSION = "s1";

    private static final ToolsAgentProperties.Permission PERMISSION =
            new ToolsAgentProperties.Permission(
                    "DEFAULT",
                    List.of("delete_order"),
                    List.of("get_customer_profile"),
                    List.of("export_orders"));

    @TempDir Path tmp;

    @Test
    void resetRestoresModeRulesDataPendingAndExports() throws IOException {
        ReActAgent agent = mock(ReActAgent.class);
        PermissionContextState custom =
                PermissionPolicyFactory.withAllowRule(
                        PermissionPolicyFactory.create(PERMISSION), "refund_order", "user");
        custom = custom.withMode(PermissionMode.EXPLORE);
        when(agent.getAgentState(USER, SESSION))
                .thenReturn(AgentState.builder().permissionContext(custom).build());

        OrderStore store = new OrderStore(tmp.resolve("orders.json"));
        store.refund("SO-9001", 1299.0, "test");
        store.export(null, tmp.resolve("exports"));
        Files.writeString(tmp.resolve("exports").resolve("manual.txt"), "x");

        PendingConfirmRegistry pending = new PendingConfirmRegistry();
        pending.put(
                USER,
                SESSION,
                "r1",
                List.of(
                        ToolUseBlock.builder()
                                .id("c1")
                                .name("refund_order")
                                .input(Map.of())
                                .build()));

        DemoResetService service =
                new DemoResetService(agent, store, pending, props(tmp.resolve("exports")));

        Map<String, Object> result = service.reset(USER, SESSION);

        verify(agent).clearContext(USER, SESSION);
        ArgumentCaptor<PermissionContextState> ctx =
                ArgumentCaptor.forClass(PermissionContextState.class);
        verify(agent).replacePermissionContext(eq(USER), eq(SESSION), ctx.capture());

        assertEquals(PermissionMode.DEFAULT, ctx.getValue().getMode());
        assertEquals(
                List.of("export_orders"), List.copyOf(ctx.getValue().getAllowRules().keySet()));
        assertFalse(pending.hasPending(USER, SESSION));
        assertEquals("PAID", store.getOrder("SO-9001").status());
        try (var files = Files.list(tmp.resolve("exports"))) {
            assertEquals(0, files.count());
        }
        assertEquals(4, result.get("orders"));
        assertEquals(0, result.get("exports"));
    }

    private ToolsAgentProperties props(Path exportDir) {
        return new ToolsAgentProperties(
                new ToolsAgentProperties.Mcp("127.0.0.1", 0, "/mcp", ""),
                PERMISSION,
                tmp.resolve("state").toString(),
                tmp.resolve("orders.json").toString(),
                exportDir.toString(),
                8,
                "test prompt");
    }
}
