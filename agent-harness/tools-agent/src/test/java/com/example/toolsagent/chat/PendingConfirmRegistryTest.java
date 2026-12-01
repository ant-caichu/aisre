package com.example.toolsagent.chat;

import static org.junit.jupiter.api.Assertions.*;

import io.agentscope.core.message.ToolCallState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.state.AgentState;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PendingConfirmRegistryTest {

    @Test
    void storesAndClearsPendingToolCalls() {
        PendingConfirmRegistry registry = new PendingConfirmRegistry();
        ToolUseBlock call =
                ToolUseBlock.builder().id("c1").name("refund_order").input(Map.of()).build();

        registry.put("demo-user", "s1", "r1", List.of(call));

        assertTrue(registry.hasPending("demo-user", "s1"));
        assertEquals("r1", registry.get("demo-user", "s1").orElseThrow().replyId());
        assertEquals("c1", registry.get("demo-user", "s1").orElseThrow().toolCalls().get(0).getId());

        registry.clear("demo-user", "s1");
        assertFalse(registry.hasPending("demo-user", "s1"));
    }

    @Test
    void findsAskingToolCallsInAgentState() {
        ToolUseBlock asking =
                ToolUseBlock.builder()
                        .id("c1")
                        .name("refund_order")
                        .input(Map.of())
                        .build()
                        .withState(ToolCallState.ASKING);
        AgentState state =
                AgentState.builder().context(List.of(new AssistantMessage(asking))).build();

        List<ToolUseBlock> found = PendingConfirmRegistry.findAsking(state);

        assertEquals(1, found.size());
        assertEquals("c1", found.get(0).getId());
        assertEquals(ToolCallState.ASKING, found.get(0).getState());
    }

    @Test
    void findAskingOnlyLooksAtLastAssistantMessage() {
        ToolUseBlock oldAsking =
                ToolUseBlock.builder()
                        .id("old")
                        .name("refund_order")
                        .input(Map.of())
                        .build()
                        .withState(ToolCallState.ASKING);
        AgentState state =
                AgentState.builder()
                        .context(
                                List.of(
                                        new AssistantMessage(oldAsking),
                                        new AssistantMessage("already answered")))
                        .build();

        assertTrue(PendingConfirmRegistry.findAsking(state).isEmpty());
    }
}
