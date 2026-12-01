package com.example.longtask.web;

import com.example.longtask.chat.LongTaskChatService;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * 长任务 API：开始/继续、审批、中断、快照、清空上下文。
 *
 * <p>sessionId 会成为状态目录的一段路径，因此和仓库其它模块一样做字符白名单校验。
 */
@RestController
@RequestMapping("/api")
public class LongTaskController {

    private static final Pattern SESSION_ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final String DEFAULT_USER = "demo-user";

    public record ChatRequest(
            String sessionId, String userId, String message, Boolean planFirst) {}

    public record ConfirmRequest(
            String sessionId, String userId, Boolean approved, String reason) {}

    private final LongTaskChatService service;

    public LongTaskController(LongTaskChatService service) {
        this.service = service;
    }

    @PostMapping(
            value = "/chat",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> chat(@RequestBody ChatRequest req) {
        if (req == null || req.message() == null || req.message().isBlank()) {
            return Flux.error(
                    new ResponseStatusException(HttpStatus.BAD_REQUEST, "message must not be blank"));
        }
        String sessionId = requireSessionId(req.sessionId());
        String userId = normalizeUser(req.userId());
        boolean planFirst = Boolean.TRUE.equals(req.planFirst());
        return service.chat(userId, sessionId, req.message().trim(), planFirst);
    }

    @PostMapping(
            value = "/confirm",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> confirm(@RequestBody ConfirmRequest req) {
        if (req == null || req.approved() == null) {
            return Flux.error(
                    new ResponseStatusException(HttpStatus.BAD_REQUEST, "approved must be provided"));
        }
        String sessionId = requireSessionId(req.sessionId());
        String userId = normalizeUser(req.userId());
        return service.confirm(userId, sessionId, req.approved(), req.reason());
    }

    @PostMapping("/sessions/{sessionId}/interrupt")
    public Mono<Map<String, Object>> interrupt(
            @PathVariable String sessionId,
            @RequestParam(name = "userId", required = false) String userId) {
        String sid = requireSessionId(sessionId);
        String uid = normalizeUser(userId);
        return Mono.fromCallable(() -> service.interrupt(uid, sid))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/sessions/{sessionId}")
    public Mono<Map<String, Object>> snapshot(
            @PathVariable String sessionId,
            @RequestParam(name = "userId", required = false) String userId) {
        String sid = requireSessionId(sessionId);
        String uid = normalizeUser(userId);
        return Mono.fromCallable(() -> service.snapshot(uid, sid))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping("/sessions/{sessionId}/reset")
    public Mono<Map<String, Object>> reset(
            @PathVariable String sessionId,
            @RequestParam(name = "userId", required = false) String userId) {
        String sid = requireSessionId(sessionId);
        String uid = normalizeUser(userId);
        return Mono.fromCallable(() -> service.reset(uid, sid))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private static String requireSessionId(String sessionId) {
        if (sessionId == null || !SESSION_ID.matcher(sessionId).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "sessionId must match [A-Za-z0-9_-]{1,64}");
        }
        return sessionId;
    }

    private static String normalizeUser(String userId) {
        return userId == null || userId.isBlank() ? DEFAULT_USER : userId.trim();
    }
}
