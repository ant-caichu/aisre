package com.example.sandboxagent.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.ExceedMaxItersEvent;
import io.agentscope.core.event.ModelCallStartEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.event.ToolCallDeltaEvent;
import io.agentscope.core.event.ToolCallEndEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultStartEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

/**
 * AgentEvent → SSE。每请求一个实例（持有轮次计数与工具参数/结果缓冲）。
 *
 * <p>与 react-agent 的 LoopEventSseMapper 同构，事件名/阶段保持一致，方便前端复用：
 * <pre>
 *   MODEL_CALL_START      → round_start
 *   THINKING_BLOCK_DELTA  → thought
 *   TOOL_CALL_START/END   → action
 *   TOOL_RESULT_END       → observation
 *   TEXT_BLOCK_DELTA      → answer
 *   AGENT_RESULT          → result
 *   EXCEED_MAX_ITERS      → limit
 *   AGENT_END             → done
 * </pre>
 */
public final class CodeLoopSseMapper {

    private final String sessionId;
    private final ObjectMapper json;
    private final AtomicInteger round = new AtomicInteger();
    private final Map<String, StringBuilder> argsBuf = new ConcurrentHashMap<>();
    private final Map<String, StringBuilder> resultBuf = new ConcurrentHashMap<>();

    public CodeLoopSseMapper(String sessionId, ObjectMapper json) {
        this.sessionId = sessionId;
        this.json = json;
    }

    public Flux<ServerSentEvent<String>> map(AgentEvent event) {
        return switch (event.getType()) {
            case AGENT_START ->
                    flux(
                            "start",
                            new LoopEvent(
                                    "AGENT_START", null, null, sessionId, null, null, null, null));
            case MODEL_CALL_START ->
                    flux(
                            "round_start",
                            new LoopEvent(
                                    "MODEL_CALL_START",
                                    "THINK",
                                    round.incrementAndGet(),
                                    null,
                                    null,
                                    null,
                                    null,
                                    null));
            case THINKING_BLOCK_DELTA ->
                    flux(
                            "thought",
                            new LoopEvent(
                                    "THINKING_BLOCK_DELTA",
                                    "THOUGHT",
                                    round.get(),
                                    null,
                                    null,
                                    null,
                                    null,
                                    ((ThinkingBlockDeltaEvent) event).getDelta()));
            case TOOL_CALL_START -> {
                ToolCallStartEvent e = (ToolCallStartEvent) event;
                argsBuf.putIfAbsent(e.getToolCallId(), new StringBuilder());
                yield flux(
                        "action",
                        new LoopEvent(
                                "TOOL_CALL_START",
                                "ACTION",
                                round.get(),
                                null,
                                e.getToolCallName(),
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
                        new LoopEvent(
                                "TOOL_CALL_END",
                                "ACTION",
                                round.get(),
                                null,
                                e.getToolCallName(),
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
                        new LoopEvent(
                                "TOOL_RESULT_END",
                                "OBSERVATION",
                                round.get(),
                                null,
                                e.getToolCallName(),
                                null,
                                String.valueOf(e.getState()),
                                buf == null ? "" : buf.toString()));
            }
            case TEXT_BLOCK_DELTA ->
                    flux(
                            "answer",
                            new LoopEvent(
                                    "TEXT_BLOCK_DELTA",
                                    "ANSWER",
                                    round.get(),
                                    null,
                                    null,
                                    null,
                                    null,
                                    ((TextBlockDeltaEvent) event).getDelta()));
            case AGENT_RESULT ->
                    flux(
                            "result",
                            new LoopEvent(
                                    "AGENT_RESULT",
                                    "ANSWER",
                                    round.get(),
                                    null,
                                    null,
                                    null,
                                    null,
                                    safeText((AgentResultEvent) event)));
            case EXCEED_MAX_ITERS -> {
                ExceedMaxItersEvent e = (ExceedMaxItersEvent) event;
                yield flux(
                        "limit",
                        new LoopEvent(
                                "EXCEED_MAX_ITERS",
                                null,
                                e.getCurrentIter(),
                                null,
                                null,
                                null,
                                null,
                                "已达到最大迭代数 " + e.getMaxIters()));
            }
            case AGENT_END ->
                    flux(
                            "done",
                            new LoopEvent(
                                    "AGENT_END", null, null, null, null, null, null, null));
            default -> Flux.empty();
        };
    }

   /** 流异常终止时兜底：只透出异常类型，完整堆栈留在服务端日志。 */
    public ServerSentEvent<String> errorEvent(Throwable err) {
        return sse(
                "error",
                new LoopEvent(
                        "STREAM_ERROR",
                        null,
                        round.get(),
                        sessionId,
                        null,
                        null,
                        null,
                        "agent 运行失败: " + err.getClass().getSimpleName()));
    }

    private static String safeText(AgentResultEvent event) {
        return event.getResult() == null ? "" : event.getResult().getTextContent();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private ServerSentEvent<String> sse(String name, LoopEvent payload) {
        String data;
        try {
            data = json.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("serialize loop event failed", ex);
        }
        return ServerSentEvent.builder(data).event(name).build();
    }

    private Flux<ServerSentEvent<String>> flux(String name, LoopEvent payload) {
        return Flux.just(sse(name, payload));
    }
}
