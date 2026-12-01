package com.example.knowledgegraph.web;

import com.example.knowledgegraph.config.KnowledgeGraphProperties;
import com.example.knowledgegraph.graph.store.GraphStore;
import com.example.knowledgegraph.reasoning.KnowledgeGraphReasoningService;
import com.example.knowledgegraph.reasoning.PreparedGraphQuery;
import com.example.knowledgegraph.web.dto.ChatRequest;
import com.example.knowledgegraph.web.dto.ChatResponse;
import com.example.knowledgegraph.web.dto.GraphViews;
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

/** 阻塞与流式知识图谱问答入口。 */
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final String DEFAULT_USER_ID = "demo-user";
    private static final int MAX_HOPS = 3;

    private final KnowledgeGraphReasoningService service;
    private final KnowledgeGraphProperties properties;
    private final ObjectMapper json;
    private final GraphStore graphStore;

    public ChatController(
            KnowledgeGraphReasoningService service,
            KnowledgeGraphProperties properties,
            ObjectMapper json,
            GraphStore graphStore) {
        this.service = service;
        this.properties = properties;
        this.json = json;
        this.graphStore = graphStore;
    }

    @PostMapping
    public Mono<ChatResponse> ask(@RequestBody ChatRequest request) {
        String sessionId = resolveSessionId(request);
        String userId = resolveUserId(request);
        int maxHops = resolveMaxHops(request);
        String message = requireMessage(request);

        PreparedGraphQuery prepared = service.prepare(sessionId, userId, message, maxHops);
        return service.ask(prepared)
                .map(
                        answer ->
                                new ChatResponse(
                                        sessionId,
                                        answer.answer(),
                                        answer.citations(),
                                        GraphViews.graph(
                                                answer.graph(), graphStore.current())));
    }

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(@RequestBody ChatRequest request) {
        String sessionId = resolveSessionId(request);
        String userId = resolveUserId(request);
        int maxHops = resolveMaxHops(request);
        String message = requireMessage(request);

        PreparedGraphQuery prepared = service.prepare(sessionId, userId, message, maxHops);
        AgentEventSseMapper mapper =
                new AgentEventSseMapper(json, sessionId, prepared.prompt().citations());
        ServerSentEvent<String> graphEvent =
                mapper.graphEvent(GraphViews.graph(prepared.graph(), graphStore.current()));

        return Flux.concat(
                Flux.just(graphEvent),
                service.stream(prepared)
                        .concatMap(mapper::map)
                        .onErrorResume(error -> Flux.just(mapper.errorEvent(error))));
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

    private int resolveMaxHops(ChatRequest request) {
        Integer requested = request.maxHops();
        int hops = requested == null ? properties.maxHops() : requested;
        return Math.max(1, Math.min(hops, MAX_HOPS));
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
