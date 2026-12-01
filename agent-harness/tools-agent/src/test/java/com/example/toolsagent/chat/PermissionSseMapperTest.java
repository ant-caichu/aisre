package com.example.toolsagent.chat;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.event.AllToolsDeniedEvent;
import io.agentscope.core.event.ConfirmResult;
import io.agentscope.core.event.RequestStopEvent;
import io.agentscope.core.event.RequireUserConfirmEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultStartEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.event.UserConfirmResultEvent;
import io.agentscope.core.message.GenerateReason;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.codec.ServerSentEvent;

class PermissionSseMapperTest {

    private final PendingConfirmRegistry pending = new PendingConfirmRegistry();
    private final PermissionSseMapper mapper =
            new PermissionSseMapper("demo-user", "s1", new ObjectMapper(), pending);

    private static final ToolUseBlock CALL =
            ToolUseBlock.builder().id("c1").name("refund_order").input(Map.of("order_no", "SO-9001")).build();

    @Test
    void confirmRequiredStoresPendingAndEmitsToolCalls() {
        ServerSentEvent<String> sse =
                mapper.map(new RequireUserConfirmEvent("r1", List.of(CALL))).blockFirst();

        assertEquals("confirm_required", sse.event());
        assertTrue(sse.data().contains("refund_order"));
        assertTrue(sse.data().contains("r1"));
        assertTrue(sse.data().contains("SO-9001"));
        assertEquals("c1", pending.get("demo-user", "s1").orElseThrow().toolCalls().get(0).getId());
    }

    @Test
    void permissionStopMapsToPaused() {
        ServerSentEvent<String> sse =
                mapper.map(new RequestStopEvent("permission asking", GenerateReason.PERMISSION_ASKING))
                        .blockFirst();

        assertEquals("paused", sse.event());
    }

    @Test
    void allToolsDeniedMapsToItsOwnEvent() {
        ServerSentEvent<String> sse = mapper.map(new AllToolsDeniedEvent(List.of(CALL))).blockFirst();

        assertEquals("all_tools_denied", sse.event());
    }

    @Test
    void confirmResultMapsToConfirmResultAndClearsPending() {
        pending.put("demo-user", "s1", "r1", List.of(CALL));

        ServerSentEvent<String> sse =
                mapper.map(new UserConfirmResultEvent("r1", List.of(new ConfirmResult(true, CALL))))
                        .blockFirst();

        assertEquals("confirm_result", sse.event());
        assertFalse(pending.hasPending("demo-user", "s1"));
    }

    @Test
    void deniedToolResultCarriesStateAndBufferedText() {
        mapper.map(new ToolResultStartEvent("r1", "c1", "refund_order")).blockLast();
        mapper.map(new ToolResultTextDeltaEvent("r1", "c1", "refund_order", "策略拒绝"))
                .blockLast();

        ServerSentEvent<String> sse =
                mapper.map(new ToolResultEndEvent("r1", "c1", "refund_order", ToolResultState.DENIED))
                        .blockFirst();

        assertEquals("observation", sse.event());
        assertTrue(sse.data().contains("DENIED"));
        assertTrue(sse.data().contains("策略拒绝"));
    }
}
