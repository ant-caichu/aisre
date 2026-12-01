package com.example.multiagent.orchestration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ExceedMaxItersEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.event.ToolCallDeltaEvent;
import io.agentscope.core.event.ToolCallEndEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultDataDeltaEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultStartEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.TextBlock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

/**
 * 一条主流拆四条泳道。
 *
 * <p>实测机制(E2E 取证修正): SubAgentTool 转发的子代理 v1 事件流以 JSON 文档序列化的形式
 * 混入父流 call_* 工具的<b>结果文本增量</b>(TOOL_RESULT_TEXT_DELTA), 尾部才是框架
 * buildResult 的交付文本("session_id: ...\n\n<正文>")。因此对 call_* 的结果缓冲做
 * <b>大括号扫描</b>: 每切出一个完整 JSON 文档就解析成泳道事件, 非 JSON 尾巴按交付正文处理。
 *
 * <p>泳道: main = 主 agent 直接事件; searcher/writer/reviewer = 由 call_* 归属。
 * 去重: 增量块(last=false)见过的泳道, 其 last=true 全量块丢弃; AGENT_RESULT 文档提取为
 * 该次派发的最终交付文本, 不重复刷屏。
 *
 * <p>每请求一实例, concatMap 串行消费。
 */
public final class MultiEventSseMapper {

    record MultiEvent(
            String agent,
            String type,
            String phase,
            Integer round,
            String toolName,
            String toolArgs,
            String resultState,
            String label,
            String text) {}

    private final ObjectMapper json;
    private final AtomicInteger mainRound = new AtomicInteger();
    private final Map<String, StringBuilder> argsBuf = new ConcurrentHashMap<>();
    /** call_* 工具的转发流缓冲: toolCallId → 未消费的 JSON 文本尾巴 */
    private final Map<String, StringBuilder> carryBuf = new ConcurrentHashMap<>();
    /** 已流式看过增量块的泳道(last=true 全量块跳过) */
    private final Set<String> streamedLanes = ConcurrentHashMap.newKeySet();
    /** toolCallId → 从 AGENT_RESULT 文档提取的最终交付 */
    private final Map<String, String> finalDeliveries = new ConcurrentHashMap<>();
    private final AtomicReference<String> capturedReport = new AtomicReference<>();

    public MultiEventSseMapper(ObjectMapper json) {
        this.json = json;
    }

    public String capturedReport() {
        return capturedReport.get();
    }

    /** 流异常终止兜底(框架错误路径不发 AGENT_END), 文案脱敏, 堆栈在服务端日志。 */
    public ServerSentEvent<String> errorEvent(Throwable err) {
        return sse(
                "error",
                new MultiEvent(
                        "main",
                        "STREAM_ERROR",
                        null,
                        mainRound.get(),
                        null,
                        null,
                        null,
                        null,
                        "协作运行失败: " + err.getClass().getSimpleName()));
    }

    // ==================== 主入口 ====================

    public Flux<ServerSentEvent<String>> map(AgentEvent event) {
        return switch (event.getType()) {
            case MODEL_CALL_START ->
                    emit(
                            "round_start",
                            new MultiEvent(
                                    "main",
                                    "MODEL_CALL_START",
                                    "THINK",
                                    mainRound.incrementAndGet(),
                                    null, null, null, null, null));
            case THINKING_BLOCK_DELTA ->
                    emit(
                            "thought",
                            new MultiEvent(
                                    "main",
                                    "THINKING_BLOCK_DELTA",
                                    "THOUGHT",
                                    mainRound.get(),
                                    null, null, null, null,
                                    ((ThinkingBlockDeltaEvent) event).getDelta()));
            case TEXT_BLOCK_DELTA ->
                    emit(
                            "answer",
                            new MultiEvent(
                                    "main",
                                    "TEXT_BLOCK_DELTA",
                                    "ANSWER",
                                    mainRound.get(),
                                    null, null, null, null,
                                    ((TextBlockDeltaEvent) event).getDelta()));
            case TOOL_CALL_START -> {
                ToolCallStartEvent e = (ToolCallStartEvent) event;
                argsBuf.putIfAbsent(e.getToolCallId(), new StringBuilder());
                String lane = laneOf(e.getToolCallName());
                if (lane != null) {
                    carryBuf.put(e.getToolCallId(), new StringBuilder());
                }
                Flux<ServerSentEvent<String>> spawn =
                        lane == null
                                ? Flux.empty()
                                : emit(
                                        "spawn",
                                        new MultiEvent(
                                                lane, "SUBAGENT_SPAWN", null, null,
                                                e.getToolCallName(), null, null,
                                                "子代理 " + lane + " 上线", null));
                yield spawn.concatWith(
                        emit(
                                "action",
                                new MultiEvent(
                                        "main", "TOOL_CALL_START", "DISPATCH",
                                        mainRound.get(), e.getToolCallName(),
                                        null, null, null, null)));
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
                yield emit(
                        "action",
                        new MultiEvent(
                                "main", "TOOL_CALL_END", "DISPATCH", mainRound.get(),
                                e.getToolCallName(),
                                buf == null || buf.isEmpty() ? null : buf.toString(),
                                null, null, null));
            }
            case TOOL_RESULT_START -> {
                String id = ((ToolResultStartEvent) event).getToolCallId();
                carryBuf.putIfAbsent(id, new StringBuilder());
                yield Flux.empty();
            }
            case TOOL_RESULT_TEXT_DELTA -> {
                ToolResultTextDeltaEvent e = (ToolResultTextDeltaEvent) event;
                String lane = laneOf(e.getToolCallName());
                if (lane == null) {
                    yield Flux.empty();
                }
                StringBuilder carry = carryBuf.computeIfAbsent(e.getToolCallId(), k -> new StringBuilder());
                carry.append(nullToEmpty(e.getDelta()));
                yield drainCarry(carry, lane, e.getToolCallId());
            }
            case TOOL_RESULT_DATA_DELTA -> {
                ToolResultDataDeltaEvent e = (ToolResultDataDeltaEvent) event;
                String lane = laneOf(e.getToolCallName());
                if (lane == null) {
                    yield Flux.empty();
                }
                StringBuilder carry = carryBuf.computeIfAbsent(e.getToolCallId(), k -> new StringBuilder());
                if (e.getData() instanceof TextBlock tb && tb.getText() != null) {
                    carry.append(tb.getText());
                }
                yield drainCarry(carry, lane, e.getToolCallId());
            }
            case TOOL_RESULT_END -> {
                ToolResultEndEvent e = (ToolResultEndEvent) event;
                String lane = laneOf(e.getToolCallName());
                StringBuilder carry = carryBuf.remove(e.getToolCallId());
                String delivery;
                if (lane == null) {
                    delivery = "";
                } else {
                    if (carry != null) {
                        drainCarry(carry, lane, e.getToolCallId()); // 收尾残余完整文档
                        delivery = tailText(carry.toString());
                    } else {
                        delivery = "";
                    }
                    String fin = finalDeliveries.remove(e.getToolCallId());
                    if (fin != null && !fin.isBlank()) {
                        delivery = fin;
                    }
                }
                Flux<ServerSentEvent<String>> laneDeliver =
                        lane == null || delivery.isEmpty()
                                ? Flux.empty()
                                : emit(
                                        "deliver",
                                        new MultiEvent(
                                                lane, "SUBAGENT_FINAL", "DELIVERY", null,
                                                null, null, null, null, delivery));
                yield Flux.concat(
                        laneDeliver,
                        emit(
                                "observation",
                                new MultiEvent(
                                        "main", "TOOL_RESULT_END", "DELIVERY",
                                        mainRound.get(), e.getToolCallName(), null,
                                        String.valueOf(e.getState()),
                                        lane == null ? null : "来自 " + lane,
                                        delivery)));
            }
            case AGENT_RESULT -> {
                String text =
                        ((io.agentscope.core.event.AgentResultEvent) event).getResult() == null
                                ? ""
                                : ((io.agentscope.core.event.AgentResultEvent) event)
                                        .getResult().getTextContent();
                capturedReport.set(text);
                yield emit(
                        "result",
                        new MultiEvent(
                                "main", "AGENT_RESULT", "HTML", mainRound.get(),
                                null, null, null, null, text));
            }
            case EXCEED_MAX_ITERS -> {
                ExceedMaxItersEvent e = (ExceedMaxItersEvent) event;
                yield emit(
                        "limit",
                        new MultiEvent(
                                "main", "EXCEED_MAX_ITERS", null, e.getCurrentIter(),
                                null, null, null, null,
                                "协调者达到最大迭代数 " + e.getMaxIters()));
            }
            case AGENT_END ->
                    emit(
                            "done",
                            new MultiEvent(
                                    "main", "AGENT_END", null, null, null, null, null, null, null));
            default -> Flux.empty();
        };
    }

    // ==================== 转发 JSON 流扫描 ====================

    /** 从 carry 中切出已完整的 JSON 文档逐个解析; carry 只保留未闭合的尾巴。 */
    private Flux<ServerSentEvent<String>> drainCarry(StringBuilder carry, String lane, String callId) {
        List<String> docs = new ArrayList<>();
        int consumed = extractCompleteDocs(carry, docs);
        if (consumed > 0) {
            carry.delete(0, consumed);
        }
        List<ServerSentEvent<String>> out = new ArrayList<>();
        for (String doc : docs) {
            out.addAll(forwardedDoc(doc, lane, callId));
        }
        return Flux.fromIterable(out);
    }

    /**
     * 字符串感知的花括号扫描: 找到深度归零处即一个完整文档。
     *
     * @return 已消费的前缀长度(含文档间空白), 0 表示尚无可切文档
     */
    private static int extractCompleteDocs(StringBuilder buf, List<String> docs) {
        int pos = 0;
        int n = buf.length();
        while (pos < n) {
            // 跳到下一个文档起点
            while (pos < n && buf.charAt(pos) != '{') {
                pos++;
            }
            if (pos >= n) {
                return pos == 0 ? 0 : trimConsumed(buf, pos, docs);
            }
            int depth = 0;
            boolean inStr = false;
            boolean esc = false;
            int i = pos;
            boolean closed = false;
            for (; i < n; i++) {
                char c = buf.charAt(i);
                if (inStr) {
                    if (esc) {
                        esc = false;
                    } else if (c == '\\') {
                        esc = true;
                    } else if (c == '"') {
                        inStr = false;
                    }
                } else if (c == '"') {
                    inStr = true;
                } else if (c == '{') {
                    depth++;
                } else if (c == '}') {
                    depth--;
                    if (depth == 0) {
                        docs.add(buf.substring(pos, i + 1));
                        pos = i + 1;
                        closed = true;
                        break;
                    }
                }
            }
            if (!closed) {
                return pos; // 文档未闭合, 尾巴保留在 carry(从当前 pos 起)
            }
        }
        return pos;
    }

    /** carry 起点到 pos 之间若非 JSON 文档残留则丢弃(如 chunk 间空白); 保留一个非'{'前缀不吞。 */
    private static int trimConsumed(StringBuilder buf, int pos, List<String> docs) {
        return pos;
    }

    /** 解析单个转发文档; 任何不符合预期的形态都静默吞掉(不污染泳道)。 */
    private List<ServerSentEvent<String>> forwardedDoc(String raw, String lane, String callId) {
        JsonNode root;
        try {
            root = json.readTree(raw);
        } catch (Exception e) {
            return List.of();
        }
        String type = root.path("type").asText("");
        boolean last = root.path("last").asBoolean(root.path("isLast").asBoolean(false));
        JsonNode msg = root.path("message");
        if ("AGENT_RESULT".equals(type) || "SUMMARY".equals(type)) {
            String text = blocksText(msg.path("content"));
            if (!text.isBlank()) {
                finalDeliveries.put(callId, text);
            }
            return List.of();
        }
        if (last && streamedLanes.contains(lane)) {
            return List.of();
        }
        if (!last) {
            streamedLanes.add(lane);
        }
        List<ServerSentEvent<String>> out = new ArrayList<>();
        JsonNode blocks = msg.path("content");
        if (blocks.isArray()) {
            for (JsonNode b : blocks) {
                out.addAll(blockToEvents(b, lane));
            }
        }
        return out;
    }

    private List<ServerSentEvent<String>> blockToEvents(JsonNode b, String lane) {
        String bt = b.path("type").asText("");
        MultiEvent e =
                switch (bt) {
                    case "thinking" ->
                            new MultiEvent(
                                    lane, "THINKING", "THOUGHT", null, null, null, null, null,
                                    firstNonBlank(b.path("thinking").asText(""), b.path("text").asText("")));
                    case "text" ->
                            new MultiEvent(
                                    lane, "TEXT", "ANSWER", null, null, null, null, null,
                                    b.path("text").asText(""));
                    case "tool_use" ->
                            new MultiEvent(
                                    lane, "TOOL_USE", "ACTION", null,
                                    b.path("name").asText(""),
                                    b.path("input").isMissingNode()
                                            ? b.path("content").asText("")
                                            : b.path("input").toString(),
                                    null, null, null);
                    case "tool_result" ->
                            new MultiEvent(
                                    lane, "TOOL_RESULT", "OBSERVATION", null,
                                    b.path("name").asText(""), null,
                                    b.path("state").asText(""), null,
                                    blocksText(b.path("output")));
                    default -> null;
                };
        if (e == null || (e.text() == null && e.toolName() == null)) {
            return List.of();
        }
        String name =
                switch (e.phase()) {
                    case "THOUGHT" -> "thought";
                    case "ANSWER" -> "answer";
                    case "ACTION" -> "action";
                    default -> "observation";
                };
        return List.of(sse(name, e));
    }

    /** buildResult 尾段: "session_id: xxx\n\n正文" → 正文。 */
    private static String tailText(String tail) {
        String s = tail.strip();
        if (s.startsWith("session_id:")) {
            int sep = s.indexOf("\n\n");
            return sep > 0 ? s.substring(sep + 2).strip() : "";
        }
        return s.startsWith("{") || s.isEmpty() ? "" : s;
    }

    private static String blocksText(JsonNode blocks) {
        if (!blocks.isArray()) {
            return blocks.asText("");
        }
        StringBuilder sb = new StringBuilder();
        for (JsonNode n : blocks) {
            String t = n.path("text").asText(n.path("thinking").asText(""));
            if (!t.isEmpty()) {
                sb.append(t);
            }
        }
        return sb.toString();
    }

    // ==================== helpers ====================

    private static String laneOf(String toolCallName) {
        if (toolCallName == null || !toolCallName.startsWith("call_")) {
            return null;
        }
        return toolCallName.substring("call_".length());
    }

    private static String firstNonBlank(String a, String b) {
        return a == null || a.isBlank() ? b : a;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private Flux<ServerSentEvent<String>> emit(String name, MultiEvent e) {
        return Flux.just(sse(name, e));
    }

    private ServerSentEvent<String> sse(String name, MultiEvent e) {
        try {
            return ServerSentEvent.builder(json.writeValueAsString(e)).event(name).build();
        } catch (Exception ex) {
            throw new IllegalStateException("serialize multi event failed", ex);
        }
    }
}
