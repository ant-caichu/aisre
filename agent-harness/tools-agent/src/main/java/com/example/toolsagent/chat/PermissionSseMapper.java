package com.example.toolsagent.chat;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.AllToolsDeniedEvent;
import io.agentscope.core.event.ExceedMaxItersEvent;
import io.agentscope.core.event.RequestStopEvent;
import io.agentscope.core.event.RequireUserConfirmEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.event.ToolCallDeltaEvent;
import io.agentscope.core.event.ToolCallEndEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultStartEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.GenerateReason;
import io.agentscope.core.message.ToolUseBlock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

/**
 * AgentEvent → SSE。每请求一个实例，持有轮次计数与工具参数/结果缓冲。
 *
 * <p>{@code REQUIRE_USER_CONFIRM} 会把真实 ToolUseBlock 存进 {@link PendingConfirmRegistry}，
 * 供后续 {@code /api/chat/confirm} 恢复时使用。
 */
public final class PermissionSseMapper {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SsePayload(
            String type,
            String phase,
            Integer round,
            String sessionId,
            String tool,
            String toolCallId,
            String state,
            String data,
            String replyId,
            List<ToolCallView> toolCalls) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ToolCallView(String id, String name, Map<String, Object> input) {}

    private final String userId;
    private final String sessionId;
    private final ObjectMapper json;
    private final PendingConfirmRegistry pending;
    private final AtomicInteger round = new AtomicInteger();
    private final Map<String, StringBuilder> argsBuf = new ConcurrentHashMap<>();
    private final Map<String, StringBuilder> resultBuf = new ConcurrentHashMap<>();

    public PermissionSseMapper(
            String userId,
            String sessionId,
            ObjectMapper json,
            PendingConfirmRegistry pending) {
        this.userId = userId;
        this.sessionId = sessionId;
        this.json = json;
        this.pending = pending;
    }

    public Flux<ServerSentEvent<String>> map(AgentEvent event) {
        return switch (event.getType()) {
            case AGENT_START -> flux("start", payload("AGENT_START", null, null, null, null, null, null, null, null));
            case MODEL_CALL_START ->
                    flux(
                            "round_start",
                            payload(
                                    "MODEL_CALL_START",
                                    "THINK",
                                    round.incrementAndGet(),
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null));
            case THINKING_BLOCK_DELTA ->
                    flux(
                            "thought",
                            payload(
                                    "THINKING_BLOCK_DELTA",
                                    "THOUGHT",
                                    round.get(),
                                    null,
                                    null,
                                    null,
                                    ((ThinkingBlockDeltaEvent) event).getDelta(),
                                    null,
                                    null));
            case TOOL_CALL_START -> {
                ToolCallStartEvent e = (ToolCallStartEvent) event;
                argsBuf.putIfAbsent(e.getToolCallId(), new StringBuilder());
                yield flux(
                        "action",
                        payload(
                                "TOOL_CALL_START",
                                "ACTION",
                                round.get(),
                                e.getToolCallName(),
                                e.getToolCallId(),
                                null,
                                null,
                                null,
                                null));
            }
            case TOOL_CALL_DELTA -> {
                ToolCallDeltaEvent e = (ToolCallDeltaEvent) event;
                argsBuf.computeIfAbsent(e.getToolCallId(), k -> new StringBuilder())
                        .append(nullToEmpty(e.getDelta()));
                yield Flux.empty();
            }
            case TOOL_CALL_END -> {
                ToolCallEndEvent e = (ToolCallEndEvent) event;
                StringBuilder buf = argsBuf.remove(e.getToolCallId());
                yield flux(
                        "action",
                        payload(
                                "TOOL_CALL_END",
                                "ACTION",
                                round.get(),
                                e.getToolCallName(),
                                e.getToolCallId(),
                                null,
                                buf == null || buf.isEmpty() ? null : buf.toString(),
                                null,
                                null));
            }
            case TOOL_RESULT_START -> {
                resultBuf.put(((ToolResultStartEvent) event).getToolCallId(), new StringBuilder());
                yield Flux.empty();
            }
            case TOOL_RESULT_TEXT_DELTA -> {
                ToolResultTextDeltaEvent e = (ToolResultTextDeltaEvent) event;
                resultBuf.computeIfAbsent(e.getToolCallId(), k -> new StringBuilder())
                        .append(nullToEmpty(e.getDelta()));
                yield Flux.empty();
            }
            case TOOL_RESULT_END -> {
                ToolResultEndEvent e = (ToolResultEndEvent) event;
                StringBuilder buf = resultBuf.remove(e.getToolCallId());
                yield flux(
                        "observation",
                        payload(
                                "TOOL_RESULT_END",
                                "OBSERVATION",
                                round.get(),
                                e.getToolCallName(),
                                e.getToolCallId(),
                                String.valueOf(e.getState()),
                                buf == null ? "" : buf.toString(),
                                null,
                                null));
            }
            case TEXT_BLOCK_DELTA ->
                    flux(
                            "answer",
                            payload(
                                    "TEXT_BLOCK_DELTA",
                                    "ANSWER",
                                    round.get(),
                                    null,
                                    null,
                                    null,
                                    ((TextBlockDeltaEvent) event).getDelta(),
                                    null,
                                    null));
            case AGENT_RESULT ->
                    flux(
                            "result",
                            payload(
                                    "AGENT_RESULT",
                                    "ANSWER",
                                    round.get(),
                                    null,
                                    null,
                                    null,
                                    safeText((AgentResultEvent) event),
                                    null,
                                    null));
            case REQUIRE_USER_CONFIRM -> {
                RequireUserConfirmEvent e = (RequireUserConfirmEvent) event;
                List<ToolUseBlock> calls = e.getToolCalls() == null ? List.of() : e.getToolCalls();
                pending.put(userId, sessionId, e.getReplyId(), calls);
                List<ToolCallView> views =
                        calls.stream()
                                .map(t -> new ToolCallView(t.getId(), t.getName(), t.getInput()))
                                .toList();
                yield flux(
                        "confirm_required",
                        payload(
                                "REQUIRE_USER_CONFIRM",
                                "HITL",
                                round.get(),
                                null,
                                null,
                                null,
                                "需要人工确认后继续",
                                e.getReplyId(),
                                views));
            }
            case USER_CONFIRM_RESULT -> {
                pending.clear(userId, sessionId);
                yield flux(
                        "confirm_result",
                        payload(
                                "USER_CONFIRM_RESULT",
                                "HITL",
                                round.get(),
                                null,
                                null,
                                null,
                                "审批结果已提交",
                                null,
                                null));
            }
            case REQUEST_STOP -> {
                RequestStopEvent e = (RequestStopEvent) event;
                boolean permissionPause = e.getGenerateReason() == GenerateReason.PERMISSION_ASKING;
                yield flux(
                        permissionPause ? "paused" : "stop",
                        payload(
                                "REQUEST_STOP",
                                permissionPause ? "HITL" : null,
                                round.get(),
                                null,
                                null,
                                null,
                                e.getReason(),
                                null,
                                null));
            }
            case ALL_TOOLS_DENIED ->
                    flux(
                            "all_tools_denied",
                            payload(
                                    "ALL_TOOLS_DENIED",
                                    null,
                                    round.get(),
                                    null,
                                    null,
                                    null,
                                    "本轮所有工具调用被拒绝",
                                    null,
                                    null));
            case EXCEED_MAX_ITERS -> {
                ExceedMaxItersEvent e = (ExceedMaxItersEvent) event;
                yield flux(
                        "limit",
                        payload(
                                "EXCEED_MAX_ITERS",
                                null,
                                e.getCurrentIter(),
                                null,
                                null,
                                null,
                                "已达到最大迭代数 " + e.getMaxIters(),
                                null,
                                null));
            }
            case AGENT_END -> flux("done", payload("AGENT_END", null, null, null, null, null, null, null, null));
            default -> Flux.empty();
        };
    }

    public ServerSentEvent<String> errorEvent(Throwable err) {
        return sse(
                "error",
                payload(
                        "STREAM_ERROR",
                        null,
                        round.get(),
                        null,
                        null,
                        null,
                        "agent 运行失败: " + err.getClass().getSimpleName(),
                        null,
                        null));
    }

    private static String safeText(AgentResultEvent event) {
        return event.getResult() == null ? "" : event.getResult().getTextContent();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private SsePayload payload(
            String type,
            String phase,
            Integer round,
            String tool,
            String toolCallId,
            String state,
            String data,
            String replyId,
            List<ToolCallView> toolCalls) {
        return new SsePayload(
                type, phase, round, sessionId, tool, toolCallId, state, data, replyId, toolCalls);
    }

    private ServerSentEvent<String> sse(String name, SsePayload payload) {
        String data;
        try {
            data = json.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("serialize sse event failed", ex);
        }
        return ServerSentEvent.builder(data).event(name).build();
    }

    private Flux<ServerSentEvent<String>> flux(String name, SsePayload payload) {
        return Flux.just(sse(name, payload));
    }
}
