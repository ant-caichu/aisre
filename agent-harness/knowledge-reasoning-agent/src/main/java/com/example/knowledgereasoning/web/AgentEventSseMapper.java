package com.example.knowledgereasoning.web;

import com.example.knowledgereasoning.knowledge.prompt.Citation;
import com.example.knowledgereasoning.web.dto.RetrievalView;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.ExceedMaxItersEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

/**
 * AgentEvent → SSE。
 *
 * <p>事件名固定为 retrieval / start / thought / action / observation / answer / result / done / error。
 * 不把上游异常 message 透出，避免 API key 等上下文进入响应体。
 */
public final class AgentEventSseMapper {

    private final ObjectMapper json;
    private final String sessionId;
    private final List<Citation> citations;

    public AgentEventSseMapper(ObjectMapper json, String sessionId, List<Citation> citations) {
        this.json = json;
        this.sessionId = sessionId;
        this.citations = List.copyOf(citations);
    }

    public Flux<ServerSentEvent<String>> map(AgentEvent event) {
        if (event == null || event.getType() == null) {
            return Flux.empty();
        }
        return switch (event.getType()) {
            case AGENT_START -> one("start", Map.of("sessionId", sessionId));
            case THINKING_BLOCK_DELTA ->
                    one(
                            "thought",
                            Map.of(
                                    "delta",
                                    nullToEmpty(
                                            ((ThinkingBlockDeltaEvent) event).getDelta())));
            case TEXT_BLOCK_DELTA ->
                    one(
                            "answer",
                            Map.of(
                                    "delta",
                                    nullToEmpty(((TextBlockDeltaEvent) event).getDelta())));
            case TOOL_CALL_START ->
                    one(
                            "action",
                            Map.of(
                                    "tool",
                                    String.valueOf(
                                            ((ToolCallStartEvent) event).getToolCallName())));
            case TOOL_RESULT_END -> {
                ToolResultEndEvent toolResult = (ToolResultEndEvent) event;
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("tool", String.valueOf(toolResult.getToolCallName()));
                payload.put("state", String.valueOf(toolResult.getState()));
                yield one("observation", payload);
            }
            case AGENT_RESULT -> {
                AgentResultEvent result = (AgentResultEvent) event;
                String answer =
                        result.getResult() == null
                                ? ""
                                : nullToEmpty(result.getResult().getTextContent());
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("answer", answer);
                payload.put("citations", citations);
                yield one("result", payload);
            }
            case AGENT_END -> one("done", Map.of());
            case EXCEED_MAX_ITERS -> {
                ExceedMaxItersEvent exceeded = (ExceedMaxItersEvent) event;
                yield one(
                        "error",
                        Map.of("message", "达到最大迭代数 " + exceeded.getMaxIters()));
            }
            default -> Flux.empty();
        };
    }

    public ServerSentEvent<String> errorEvent(Throwable error) {
        return sse(
                "error",
                Map.of("message", "agent 运行失败: " + error.getClass().getSimpleName()));
    }

    public ServerSentEvent<String> retrievalEvent(RetrievalView retrieval) {
        return sse("retrieval", retrieval);
    }

    private Flux<ServerSentEvent<String>> one(String event, Object payload) {
        return Flux.just(sse(event, payload));
    }

    private ServerSentEvent<String> sse(String event, Object payload) {
        try {
            return ServerSentEvent.builder(json.writeValueAsString(payload))
                    .event(event)
                    .build();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("serialize SSE event failed: " + event, e);
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
