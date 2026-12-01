package com.example.longtask.chat;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.ExceedMaxItersEvent;
import io.agentscope.core.event.RequireUserConfirmEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.event.ToolCallDeltaEvent;
import io.agentscope.core.event.ToolCallEndEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultStartEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.ToolUseBlock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

/**
 * AgentEvent 流 → SSE 流。每请求一个实例（持有该请求的轮次计数与参数/结果缓冲区）。
 *
 * <p>与 react-agent 的 mapper 同构，额外补齐长任务关心的三类事件：
 * <ul>
 *   <li>{@code REQUIRE_USER_CONFIRM} → {@code confirm_required}：Plan Mode 的 plan_exit
 *       或 publish_report 触发审批；同时把真实 ToolUseBlock 存进 PendingConfirmRegistry；</li>
 *   <li>{@code USER_CONFIRM_RESULT} → {@code confirm_result}；</li>
 *   <li>{@code ALL_TOOLS_DENIED} / {@code REQUEST_STOP}：把"全被拒绝/主动停止"显式透出。</li>
 * </ul>
 */
public final class LongTaskSseMapper {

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

    public LongTaskSseMapper(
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
            // 框架构造 AgentStartEvent 时 sessionId 恒为 null；payload 统一回传请求自己的 sessionId
            case AGENT_START ->
                    flux("start", payload("AGENT_START", null, null, null, null, null, null, null, null));
            case MODEL_CALL_START ->
                    flux("round_start", payload("MODEL_CALL_START", "THINK", round.incrementAndGet(), null, null, null, null, null, null));
            case THINKING_BLOCK_DELTA ->
                    flux("thought", payload("THINKING_BLOCK_DELTA", "THOUGHT", round.get(), null, null, null, ((ThinkingBlockDeltaEvent) event).getDelta(), null, null));
            case TOOL_CALL_START -> {
                ToolCallStartEvent e = (ToolCallStartEvent) event;
                argsBuf.putIfAbsent(e.getToolCallId(), new StringBuilder());
                yield flux("action", payload("TOOL_CALL_START", "ACTION", round.get(), e.getToolCallName(), e.getToolCallId(), null, null, null, null));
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
                yield flux("action", payload("TOOL_CALL_END", "ACTION", round.get(), e.getToolCallName(), e.getToolCallId(), null, buf == null || buf.isEmpty() ? null : buf.toString(), null, null));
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
                yield flux("observation", payload("TOOL_RESULT_END", "OBSERVATION", round.get(), e.getToolCallName(), e.getToolCallId(), String.valueOf(e.getState()), buf == null ? "" : buf.toString(), null, null));
            }
            case TEXT_BLOCK_DELTA ->
                    flux("answer", payload("TEXT_BLOCK_DELTA", "ANSWER", round.get(), null, null, null, ((TextBlockDeltaEvent) event).getDelta(), null, null));
            case AGENT_RESULT ->
                    flux("result", payload("AGENT_RESULT", "ANSWER", round.get(), null, null, null, safeText((AgentResultEvent) event), null, null));
            case REQUIRE_USER_CONFIRM -> {
                RequireUserConfirmEvent e = (RequireUserConfirmEvent) event;
                List<ToolUseBlock> calls = e.getToolCalls() == null ? List.of() : e.getToolCalls();
                pending.put(userId, sessionId, e.getReplyId(), calls);
                List<ToolCallView> views =
                        calls.stream()
                                .map(t -> new ToolCallView(t.getId(), t.getName(), t.getInput()))
                                .toList();
                yield flux("confirm_required", payload("REQUIRE_USER_CONFIRM", "HITL", round.get(), null, null, null, "需要人工确认后继续", e.getReplyId(), views));
            }
            case USER_CONFIRM_RESULT ->
                    flux("confirm_result", payload("USER_CONFIRM_RESULT", "HITL", round.get(), null, null, null, "审批结果已提交", null, null));
            case EXCEED_MAX_ITERS -> {
                ExceedMaxItersEvent e = (ExceedMaxItersEvent) event;
                yield flux("limit", payload("EXCEED_MAX_ITERS", null, e.getCurrentIter(), null, null, null, "已达到最大迭代数 " + e.getMaxIters(), null, null));
            }
            case REQUEST_STOP ->
                    flux("stop", payload("REQUEST_STOP", null, round.get(), null, null, null, "运行被请求停止", null, null));
            case ALL_TOOLS_DENIED ->
                    flux("all_tools_denied", payload("ALL_TOOLS_DENIED", null, round.get(), null, null, null, "本轮所有工具调用被拒绝", null, null));
            case AGENT_END ->
                    flux("done", payload("AGENT_END", null, null, null, null, null, null, null, null));
            default -> Flux.empty();
        };
    }

    /** 流异常终止时的兜底 error 事件（由 ChatService.onErrorResume 调用）。 */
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
                        // 只透出异常类型：上游 provider 报文可能包含 request id / 敏感上下文，
                        // 完整堆栈留在服务端日志（与 react-agent 的约定一致）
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

    /** 9 参数版本：sessionId 由 mapper 实例统一填充，避免每个分支重复传。 */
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
