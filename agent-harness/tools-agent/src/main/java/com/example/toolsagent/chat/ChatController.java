package com.example.toolsagent.chat;

import java.util.Map;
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
import reactor.core.scheduler.Schedulers;

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private static final String USER_ID = "demo-user";
    private static final Pattern SESSION_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    public record ChatRequest(String sessionId, String message) {}

    public record ConfirmRequest(String sessionId, Boolean approved, String reason, Boolean remember) {}

    public record ResetRequest(String sessionId) {}

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(@RequestBody ChatRequest request) {
        if (request.message() == null || request.message().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "message must not be blank");
        }
        String sid = sessionIdOrDefault(request.sessionId());
        return Flux.defer(() -> chatService.stream(USER_ID, sid, request.message()))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping(value = "/confirm", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> confirm(@RequestBody ConfirmRequest request) {
        if (request.approved() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "approved must not be null");
        }
        String sid = requireSession(request.sessionId());
        return Flux.defer(
                        () ->
                                chatService.confirm(
                                        USER_ID,
                                        sid,
                                        request.approved(),
                                        request.reason(),
                                        Boolean.TRUE.equals(request.remember())))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping("/reset")
    public Mono<Map<String, Object>> reset(@RequestBody ResetRequest request) {
        String sid = requireSession(request.sessionId());
        return Mono.fromCallable(() -> chatService.reset(USER_ID, sid))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private static String sessionIdOrDefault(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return UUID.randomUUID().toString();
        }
        return requireSession(sessionId);
    }

    private static String requireSession(String sessionId) {
        if (sessionId == null || !SESSION_ID.matcher(sessionId).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "sessionId must match [A-Za-z0-9_-]{1,64}");
        }
        return sessionId;
    }
}
