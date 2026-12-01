package com.example.longtask.chat;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.ToolCallState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.state.AgentState;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PendingConfirmRegistryTest {

    @Test
    void storesAndClearsPendingToolCallsPerSession() {
        PendingConfirmRegistry registry = new PendingConfirmRegistry();
        ToolUseBlock block = new ToolUseBlock("call-1", "plan_exit", Map.of("rationale", "ok"));

        registry.put("u1", "s1", "reply-1", List.of(block));

        assertThat(registry.get("u1", "s1")).isPresent();
        assertThat(registry.get("u1", "s1").orElseThrow().replyId()).isEqualTo("reply-1");
        assertThat(registry.get("u1", "s1").orElseThrow().toolCalls()).containsExactly(block);
        assertThat(registry.get("u1", "s2")).isEmpty();

        registry.clear("u1", "s1");
        assertThat(registry.get("u1", "s1")).isEmpty();
    }

    @Test
    void findsAskingToolCallsInPersistedAgentState() {
        ToolUseBlock asking =
                new ToolUseBlock("call-1", "plan_exit", Map.of()).withState(ToolCallState.ASKING);
        ToolUseBlock finished =
                new ToolUseBlock("call-2", "publish_report", Map.of())
                        .withState(ToolCallState.FINISHED);
        ToolUseBlock plain = new ToolUseBlock("call-3", "inspect_dataset", Map.of());

        Msg assistant =
                Msg.builder()
                        .role(MsgRole.ASSISTANT)
                        .content(List.of(asking, finished, plain))
                        .build();
        AgentState state = AgentState.builder().context(List.of(assistant)).build();

        List<ToolUseBlock> found = PendingConfirmRegistry.findAsking(state);

        assertThat(found).extracting(ToolUseBlock::getId).containsExactly("call-1");
    }

    @Test
    void findAskingToleratesEmptyState() {
        assertThat(PendingConfirmRegistry.findAsking(null)).isEmpty();
        assertThat(PendingConfirmRegistry.findAsking(AgentState.builder().build())).isEmpty();
    }
}
