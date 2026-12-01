package com.example.toolsagent.chat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.toolsagent.config.PermissionPolicyFactory;
import com.example.toolsagent.config.ToolsAgentProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentStartEvent;
import io.agentscope.core.event.ConfirmResult;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolCallState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.state.AgentState;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;


class ChatServiceTest {

    private static final String USER = "demo-user";
    private static final String SESSION = "s1";

    private static final ToolsAgentProperties.Permission PERMISSION =
            new ToolsAgentProperties.Permission(
                    "DEFAULT",
                    List.of("delete_order"),
                    List.of("get_customer_profile"),
                    List.of("export_orders"));

    private final ReActAgent agent = mock(ReActAgent.class);
    private final PendingConfirmRegistry pending = new PendingConfirmRegistry();
    private final DemoResetService resetService = mock(DemoResetService.class);
    private final ChatService chat =
            new ChatService(agent, new ObjectMapper(), pending, resetService);

    @BeforeEach
    void stubAgent() {
        PermissionContextState context = PermissionPolicyFactory.create(PERMISSION);
        when(agent.getAgentState(USER, SESSION))
                .thenReturn(AgentState.builder().permissionContext(context).build());
        when(agent.streamEvents(anyList(), any(RuntimeContext.class)))
                .thenReturn(Flux.just(new AgentStartEvent(SESSION, "r1", "tools-agent")));
    }

    @Test
    void streamRejectsWhileApprovalPending() {
        pending.put(USER, SESSION, "r1", List.of(call("c1", "refund_order")));

        StepVerifier.create(chat.stream(USER, SESSION, "hi"))
                .expectErrorSatisfies(
                        err -> {
                            ResponseStatusException e = (ResponseStatusException) err;
                            assertEquals(HttpStatus.CONFLICT, e.getStatusCode());
                        })
                .verify();
    }

    @Test
    void approveAndRememberPersistsAllowRule() {
        pending.put(USER, SESSION, "r1", List.of(call("c1", "refund_order")));

        chat.confirm(USER, SESSION, true, "ok", true).blockLast();

        List<ConfirmResult> results = capturedConfirmResults();
        assertEquals(1, results.size());
        assertTrue(results.get(0).isConfirmed());
        assertEquals("c1", results.get(0).getToolCall().getId());

        ArgumentCaptor<PermissionContextState> ctx =
                ArgumentCaptor.forClass(PermissionContextState.class);
        verify(agent).replacePermissionContext(eq(USER), eq(SESSION), ctx.capture());
        assertTrue(ctx.getValue().getAllowRules().containsKey("refund_order"));
    }

    @Test
    void askRuleDrivenToolCannotBeRemembered() {
        pending.put(USER, SESSION, "r1", List.of(call("c1", "get_customer_profile")));

        chat.confirm(USER, SESSION, true, "ok", true).blockLast();

        verify(agent, never()).replacePermissionContext(any(), any(), any());
        assertTrue(capturedConfirmResults().get(0).getRules().isEmpty());
    }

    @Test
    void rejectDoesNotPersistRules() {
        pending.put(USER, SESSION, "r1", List.of(call("c1", "refund_order")));

        chat.confirm(USER, SESSION, false, "no", true).blockLast();

        verify(agent, never()).replacePermissionContext(any(), any(), any());
        assertFalse(capturedConfirmResults().get(0).isConfirmed());
    }

    @Test
    void confirmWithoutPendingIsBadRequest() {
        StepVerifier.create(chat.confirm(USER, SESSION, true, null, false))
                .expectErrorSatisfies(
                        err -> {
                            ResponseStatusException e = (ResponseStatusException) err;
                            assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());
                        })
                .verify();
    }

    @Test
    void recoversPendingFromAgentStateWhenRegistryIsEmpty() {
        ToolUseBlock asking =
                ToolUseBlock.builder()
                        .id("c1")
                        .name("refund_order")
                        .input(Map.of())
                        .build()
                        .withState(ToolCallState.ASKING);
        AgentState paused =
                AgentState.builder()
                        .permissionContext(PermissionPolicyFactory.create(PERMISSION))
                        .context(List.of(new AssistantMessage(asking)))
                        .build();
        when(agent.getAgentState(USER, SESSION)).thenReturn(paused);

        StepVerifier.create(chat.stream(USER, SESSION, "hi"))
                .expectErrorSatisfies(
                        err -> {
                            ResponseStatusException e = (ResponseStatusException) err;
                            assertEquals(HttpStatus.CONFLICT, e.getStatusCode());
                        })
                .verify();

        chat.confirm(USER, SESSION, true, null, false).blockLast();

        List<ConfirmResult> results = capturedConfirmResults();
        assertEquals(1, results.size());
        assertEquals("c1", results.get(0).getToolCall().getId());
    }

    @SuppressWarnings("unchecked")
    private List<ConfirmResult> capturedConfirmResults() {
        ArgumentCaptor<List<Msg>> captor = ArgumentCaptor.forClass(List.class);
        verify(agent).streamEvents(captor.capture(), any(RuntimeContext.class));
        Msg resume = captor.getValue().get(0);
        Object raw = resume.getMetadata().get(Msg.METADATA_CONFIRM_RESULTS);
        return (List<ConfirmResult>) raw;
    }

    private static ToolUseBlock call(String id, String name) {
        return ToolUseBlock.builder().id(id).name(name).input(Map.of()).build();
    }
}
