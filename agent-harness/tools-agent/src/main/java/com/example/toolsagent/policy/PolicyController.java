package com.example.toolsagent.policy;

import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@RestController
@RequestMapping("/api/policy")
public class PolicyController {

    private static final String USER_ID = "demo-user";
    private static final Pattern SESSION_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final PolicyService service;

    public PolicyController(PolicyService service) {
        this.service = service;
    }

    public record CheckRequest(String sessionId, String toolName, Map<String, Object> input) {}

    public record ModeRequest(String sessionId, String mode) {}

    @GetMapping
    public Mono<Map<String, Object>> snapshot(@RequestParam String sessionId) {
        String sid = validSession(sessionId);
        return Mono.fromCallable(() -> service.snapshot(USER_ID, sid))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping("/check")
    public Mono<Map<String, Object>> check(@RequestBody CheckRequest request) {
        if (request.toolName() == null || request.toolName().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "toolName must not be blank");
        }
        String sid = validSession(request.sessionId());
        return Mono.fromCallable(
                        () ->
                                service.check(
                                        USER_ID, sid, request.toolName(), request.input()))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping("/mode")
    public Mono<Map<String, Object>> mode(@RequestBody ModeRequest request) {
        if (request.mode() == null || request.mode().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "mode must not be blank");
        }
        String sid = validSession(request.sessionId());
        return Mono.fromCallable(
                        () -> Map.<String, Object>of("mode", service.switchMode(USER_ID, sid, request.mode())))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private static String validSession(String sessionId) {
        if (sessionId == null || !SESSION_ID.matcher(sessionId).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "sessionId must match [A-Za-z0-9_-]{1,64}");
        }
        return sessionId;
    }
}
