package com.example.skillagent.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.event.AgentEndEvent;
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
 * AgentEvent 流 → SSE 流。每请求一个实例(持有该请求的轮次计数与参数/结果缓冲区)。
 *
 * <p>ReAct 循环与 SSE 事件名的对应(这是"体现 loop"的核心映射):
 * <pre>
 *   MODEL_CALL_START      → event: round_start   新一轮思考开始
 *   THINKING_BLOCK_DELTA  → event: thought       Thought: 模型真实思维链增量(enable-thinking 开启时)
 *   TOOL_CALL_START/END   → event: action        Action: 模型决定调用哪个工具(END 带完整入参)
 *   TOOL_RESULT_END       → event: observation   Observation: 工具返回结果全文 + 执行状态
 *   TEXT_BLOCK_DELTA      → event: answer        最终回答增量
 *   AGENT_RESULT          → event: result        最终答案全文
 *   EXCEED_MAX_ITERS      → event: limit         循环熔断
 *   AGENT_START/END       → event: start/done    整次运行边界
 * </pre>
 *
 * <p>注: TOOL_CALL_DELTA / TOOL_RESULT_TEXT_DELTA 只用于缓冲区累积, 不单独下发,
 * 避免 curl 输出太碎; 前端页面若想要打字机效果可改为透传。
 */
public final class LoopEventSseMapper {

    private final String sessionId;
    private final ObjectMapper json;
    private final AtomicInteger round = new AtomicInteger();
    /** toolCallId → 入参 JSON 增量缓冲 */
    private final Map<String, StringBuilder> argsBuf = new ConcurrentHashMap<>();
    /** toolCallId → 结果文本增量缓冲 */
    private final Map<String, StringBuilder> resultBuf = new ConcurrentHashMap<>();

    public LoopEventSseMapper(String sessionId, ObjectMapper json) {
        this.sessionId = sessionId;
        this.json = json;
    }

    public Flux<ServerSentEvent<String>> map(AgentEvent event) {
        return switch (event.getType()) {
            // 注意: 框架构造 AgentStartEvent 时 sessionId 恒为 null(ReActAgent.java:1045),
            // 必须用本请求自己生成的 sessionId 回传, 否则匿名会话无法续接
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
                // putIfAbsent: provider 可能对同一 toolCallId 分段下发多轮 START..END, 避免清掉已缓冲参数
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

    /**
     * 流异常终止时的兜底 error 事件(由 ChatService.onErrorResume 调用)。
     * 文案只透出异常类型, 不透传上游报文, 避免把 api-key 等敏感上下文带进响应体;
     * 完整堆栈在服务端日志。框架在错误终止时不发 AGENT_END, 此事件即该流的最后一个事件。
     */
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
