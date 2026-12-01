package com.example.plact.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.event.AgentEvent;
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
import com.example.plact.model.Plan;
import com.example.plact.model.PlanStep;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

/**
 * 一次计划运行的 SSE 事件组装(每 approve 订阅一个实例; concatMap 保证串行推进, 无并发写)。
 *
 * <p>两层事件汇成一条流: 计划层(plan/step_started/step_finished/summary/done/error) 由
 * 本类的显式方法产出; 步内 ReAct 层(thought/action/observation/answer/limit) 由 map(AgentEvent)
 * 从 executor.streamEvents 翻译, 自动携带当前 stepId 与该步内的 round。
 */
public final class PlactSseMapper {

    private static final Logger log = LoggerFactory.getLogger(PlactSseMapper.class);
    private static final int MAX_LOG_LEN = 200;

    private final ObjectMapper json;
    private final AtomicInteger round = new AtomicInteger();
    private volatile int currentStep;
    private final Map<String, StringBuilder> argsBuf = new ConcurrentHashMap<>();
    private final Map<String, StringBuilder> resultBuf = new ConcurrentHashMap<>();

    public PlactSseMapper(ObjectMapper json) {
        this.json = json;
    }

    // ---------- 计划层事件 ----------

    public ServerSentEvent<String> planEvent(Plan plan) {
        return sse("plan", PlactEvent.plan(plan));
    }

    public ServerSentEvent<String> stepStarted(PlanStep step) {
        round.set(0);
        currentStep = step.id();
        return sse("step_started", PlactEvent.stepStarted(step.id(), step.title()));
    }

    public ServerSentEvent<String> stepFinished(PlanStep step, String result) {
        return sse("step_finished", PlactEvent.stepFinished(step.id(), result));
    }

    public ServerSentEvent<String> summaryEvent(String text) {
        return sse("summary", PlactEvent.summary(text));
    }

    public ServerSentEvent<String> done() {
        return sse("done", PlactEvent.done());
    }

    /** 错误文案只透出异常类型(同 react-agent 的脱敏策略) */
    public ServerSentEvent<String> errorEvent(Throwable err) {
        return sse("error", PlactEvent.error("计划执行失败: " + err.getClass().getSimpleName()));
    }

    // ---------- 步内 ReAct 层事件 ----------

    public Flux<ServerSentEvent<String>> map(AgentEvent event) {
        int step = currentStep;
        return switch (event.getType()) {
            case MODEL_CALL_START ->
                    sseFlux(
                            "round_start",
                            new PlactEvent(
                                    "MODEL_CALL_START",
                                    "THINK",
                                    step,
                                    round.incrementAndGet(),
                                    null,
                                    null,
                                    null,
                                    null,
                                    null));
            case THINKING_BLOCK_DELTA ->
                    sseFlux(
                            "thought",
                            new PlactEvent(
                                    "THINKING_BLOCK_DELTA",
                                    "THOUGHT",
                                    step,
                                    round.get(),
                                    null,
                                    null,
                                    null,
                                    null,
                                    ((ThinkingBlockDeltaEvent) event).getDelta()));
            case TOOL_CALL_START -> {
                ToolCallStartEvent e = (ToolCallStartEvent) event;
                argsBuf.putIfAbsent(e.getToolCallId(), new StringBuilder());
                yield sseFlux(
                        "action",
                        new PlactEvent(
                                "TOOL_CALL_START",
                                "ACTION",
                                step,
                                round.get(),
                                e.getToolCallName(),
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
                yield sseFlux(
                        "action",
                        new PlactEvent(
                                "TOOL_CALL_END",
                                "ACTION",
                                step,
                                round.get(),
                                e.getToolCallName(),
                                buf == null || buf.isEmpty() ? null : buf.toString(),
                                null,
                                null,
                                null));
            }
            case TOOL_RESULT_START -> {
                resultBuf.put(
                        ((ToolResultStartEvent) event).getToolCallId(), new StringBuilder());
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
                yield sseFlux(
                        "observation",
                        new PlactEvent(
                                "TOOL_RESULT_END",
                                "OBSERVATION",
                                step,
                                round.get(),
                                e.getToolCallName(),
                                null,
                                String.valueOf(e.getState()),
                                null,
                                buf == null ? "" : buf.toString()));
            }
            case TEXT_BLOCK_DELTA ->
                    sseFlux(
                            "answer",
                            new PlactEvent(
                                    "TEXT_BLOCK_DELTA",
                                    "ANSWER",
                                    step,
                                    round.get(),
                                    null,
                                    null,
                                    null,
                                    null,
                                    ((TextBlockDeltaEvent) event).getDelta()));
            case EXCEED_MAX_ITERS -> {
                ExceedMaxItersEvent e = (ExceedMaxItersEvent) event;
                yield sseFlux(
                        "limit",
                        PlactEvent.limit(
                                step, "步骤内循环达到上限 " + e.getMaxIters() + ", 该步以中断收尾"));
            }
            // AGENT_START/AGENT_END/AGENT_RESULT 是"步"粒度事件(每次 streamEvents 一对),
            // 计划粒度有自己的 step_started/step_finished, 这里不重复下发
            default -> Flux.empty();
        };
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private Flux<ServerSentEvent<String>> sseFlux(String name, PlactEvent payload) {
        return Flux.just(sse(name, payload));
    }

    private static void logEvent(String name, PlactEvent payload) {
        String line = formatLog(name, payload);
        switch (name) {
            case "error" -> log.warn(line);
            case "thought", "answer" -> log.debug(line);
            default -> log.info(line);
        }
    }

    private static String formatLog(String name, PlactEvent p) {
        StringBuilder out = new StringBuilder("[plact] ").append(name);
        appendField(out, "step", p.stepId());
        appendField(out, "round", p.round());
        if (p.type() != null && !p.type().equalsIgnoreCase(name)) {
            out.append(' ').append(p.type());
        }
        appendField(out, "tool", p.toolName());
        appendField(out, "args", p.toolArgs());
        appendField(out, "state", p.resultState());
        if (p.plan() != null) {
            appendField(out, "plan", String.valueOf(p.plan()));
        }
        if (p.text() != null && !p.text().isBlank()) {
            out.append(" | ").append(truncate(p.text()));
        }
        return out.toString();
    }

    private static void appendField(StringBuilder out, String key, Object value) {
        if (value != null) {
            out.append(' ').append(key).append('=').append(truncate(String.valueOf(value)));
        }
    }

    private static String truncate(String value) {
        // 保证一事件一行: LLM/工具文本里的换行会打散日志, 也可能被用于伪造日志行
        String oneLine = value.replace('\r', ' ').replace('\n', ' ');
        return oneLine.length() <= MAX_LOG_LEN
                ? oneLine
                : oneLine.substring(0, MAX_LOG_LEN) + "…";
    }

    private ServerSentEvent<String> sse(String name, PlactEvent payload) {
        logEvent(name, payload);
        String data;
        try {
            data = json.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("serialize plact event failed", ex);
        }
        return ServerSentEvent.builder(data).event(name).build();
    }
}
