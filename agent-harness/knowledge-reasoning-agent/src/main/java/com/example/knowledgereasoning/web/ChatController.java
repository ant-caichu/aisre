package com.example.knowledgereasoning.web;

import com.example.knowledgereasoning.config.KnowledgeReasoningProperties;
import com.example.knowledgereasoning.reasoning.KnowledgeReasoningService;
import com.example.knowledgereasoning.reasoning.PreparedQuery;
import com.example.knowledgereasoning.web.dto.ChatRequest;
import com.example.knowledgereasoning.web.dto.ChatResponse;
import com.example.knowledgereasoning.web.dto.Views;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** 阻塞与流式问答入口。 */
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final String DEFAULT_USER_ID = "demo-user";

    private final KnowledgeReasoningService service;
    private final KnowledgeReasoningProperties properties;
    private final ObjectMapper json;

    public ChatController(
            KnowledgeReasoningService service,
            KnowledgeReasoningProperties properties,
            ObjectMapper json) {
        this.service = service;
        this.properties = properties;
        this.json = json;
    }

    /** 阻塞式问答：只返回最终答案、引用和本次检索。 */
    @PostMapping
    public Mono<ChatResponse> ask(@RequestBody ChatRequest request) {
        String sessionId = resolveSessionId(request);
        String userId = resolveUserId(request);
        int topK = resolveTopK(request);
        String message = requireMessage(request);

        PreparedQuery prepared = service.prepare(sessionId, userId, message, topK);
        return service.ask(prepared)
                .map(
                        answer ->
                                new ChatResponse(
                                        sessionId,
                                        answer.answer(),
                                        answer.citations(),
                                        Views.retrieval(answer.retrieval())));
    }

    /**
     * SSE 流：先发 retrieval（检索依据），再转发 Agent 的 thought/action/observation/answer/result。
     *
     * <pre>
     * curl -N -X POST localhost:8892/api/chat/stream -H 'Content-Type: application/json' \
     *   -d '{"sessionId":"demo-1","message":"保价丢件怎么赔？"}'
     * </pre>
     */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(@RequestBody ChatRequest request) {
        String sessionId = resolveSessionId(request);
        String userId = resolveUserId(request);
        int topK = resolveTopK(request);
        String message = requireMessage(request);

        PreparedQuery prepared = service.prepare(sessionId, userId, message, topK);
        AgentEventSseMapper mapper =
                new AgentEventSseMapper(json, sessionId, prepared.prompt().citations());
        ServerSentEvent<String> retrieval =
                mapper.retrievalEvent(Views.retrieval(prepared.retrieval()));

        return Flux.concat(
                Flux.just(retrieval),
                service.stream(prepared)
                        .concatMap(mapper::map)
                        .onErrorResume(
                                error -> Flux.just(mapper.errorEvent(error))));
    }

    private String resolveSessionId(ChatRequest request) {
        String sessionId = request.sessionId();
        if (sessionId == null || sessionId.isBlank()) {
            return UUID.randomUUID().toString();
        }
        return requireId(sessionId.trim(), "sessionId");
    }

    private String resolveUserId(ChatRequest request) {
        String userId = request.userId();
        if (userId == null || userId.isBlank()) {
            return DEFAULT_USER_ID;
        }
        return requireId(userId.trim(), "userId");
    }

    private int resolveTopK(ChatRequest request) {
        Integer requested = request.topK();
        if (requested == null) {
            return properties.topK();
        }
        return Math.max(1, Math.min(requested, KnowledgeReasoningService.MAX_TOP_K));
    }

    private static String requireId(String value, String name) {
        if (!ID.matcher(value).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, name + " must match [A-Za-z0-9_-]{1,64}");
        }
        return value;
    }

    private static String requireMessage(ChatRequest request) {
        String message = request.message();
        if (message == null || message.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "message must not be blank");
        }
        return message;
    }
}
