package com.example.sandboxagent.web;

import java.util.LinkedHashMap;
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

/**
 * 对话入口。与 react-agent 保持同样的 session 语义和 SSE 事件命名。
 */
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    /** sessionId/userId 会参与 AgentStateStore 的落盘路径段，入口层收紧字符集与长度。 */
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private static final String DEFAULT_USER = "demo-user";

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    public record ChatRequest(String userId, String sessionId, String message) {}

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(@RequestBody ChatRequest request) {
        return chatService.stream(
                resolveUserId(request), resolveSessionId(request), requireMessage(request));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public Mono<Map<String, Object>> ask(@RequestBody ChatRequest request) {
        String userId = resolveUserId(request);
        String sessionId = resolveSessionId(request);
        return chatService
                .ask(userId, sessionId, requireMessage(request))
                .map(
                        answer -> {
                            Map<String, Object> out = new LinkedHashMap<>();
                            out.put("userId", userId);
                            out.put("sessionId", sessionId);
                            out.put("answer", answer);
                            return out;
                        });
    }

    private static String resolveUserId(ChatRequest request) {
        String userId = request.userId();
        if (userId == null || userId.isBlank()) {
            return DEFAULT_USER;
        }
        userId = userId.trim();
        requireSafe(userId, "userId");
        return userId;
    }

    private static String resolveSessionId(ChatRequest request) {
        String sid = request.sessionId();
        if (sid == null || sid.isBlank()) {
            return UUID.randomUUID().toString();
        }
        sid = sid.trim();
        requireSafe(sid, "sessionId");
        return sid;
    }

    private static void requireSafe(String value, String field) {
        if (!SAFE_ID.matcher(value).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, field + " must match [A-Za-z0-9_-]{1,64}");
        }
    }

    private static String requireMessage(ChatRequest request) {
        String msg = request.message();
        if (msg == null || msg.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "message must not be blank");
        }
        return msg;
    }
}
