package com.example.reactagent.chat;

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

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    /**
     * sessionId 白名单: 它会直接作为 JsonFileAgentStateStore 的目录段落盘。
     * 框架的 safeSegment 已防路径穿越(非法字符会 Base64 化), 但 "." 等单段名仍在白名单内,
     * 且任意长 id 会产生超长目录名——在入口层收紧为可打印安全字符。
     */
    private static final Pattern SESSION_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    public record ChatRequest(String sessionId, String message) {}

    /**
     * SSE 流式对话, 逐事件暴露 ReAct 循环:
     * <pre>
     * curl -N -X POST localhost:8881/api/chat/stream -H 'Content-Type: application/json' \
     *   -d '{"sessionId":"demo-1","message":"客户C001的订单到哪了?现在几点?"}'
     * </pre>
     * sessionId 缺省时服务端生成(UUID)并在 start 事件里回传; 同一 sessionId 即同一会话(跨请求记忆)。
     */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(@RequestBody ChatRequest request) {
        return chatService.stream(resolveSessionId(request), requireMessage(request));
    }

    /** 阻塞式对话, 只返回最终答案 */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public Mono<Map<String, Object>> ask(@RequestBody ChatRequest request) {
        String sessionId = resolveSessionId(request);
        return chatService.ask(sessionId, requireMessage(request))
                .map(answer -> Map.of("sessionId", sessionId, "answer", answer));
    }

    private static String resolveSessionId(ChatRequest request) {
        String sid = request.sessionId();
        if (sid == null || sid.isBlank()) {
            return UUID.randomUUID().toString();
        }
        sid = sid.trim();
        if (!SESSION_ID.matcher(sid).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "sessionId must match [A-Za-z0-9_-]{1,64}");
        }
        return sid;
    }

    private static String requireMessage(ChatRequest request) {
        String msg = request.message();
        if (msg == null || msg.isBlank()) {
            // WebFlux 下普通异常一律兜底 500, 必须用 ResponseStatusException 才是 400
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "message must not be blank");
        }
        return msg;
    }
}
