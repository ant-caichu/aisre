package com.example.a2aclient.web;

import com.example.a2aclient.config.A2aClientProperties;
import com.example.a2aclient.service.A2aClientService;
import com.example.a2aclient.service.ChatResult;
import io.a2a.spec.AgentCard;
import io.agentscope.core.a2a.agent.card.AgentCardResolver;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * A2A 客户端对外 API。
 *
 * <pre>
 * POST /api/chat         {"message":"客户 C001 的订单到哪了?"}
 * GET  /api/remote/card  查看 well-known 发现到的远端 AgentCard（不消耗 LLM）
 * </pre>
 */
@RestController
@RequestMapping("/api")
public class ChatController {

    private final A2aClientService service;
    private final AgentCardResolver agentCardResolver;
    private final A2aClientProperties props;

    public ChatController(
            A2aClientService service,
            AgentCardResolver agentCardResolver,
            A2aClientProperties props) {
        this.service = service;
        this.agentCardResolver = agentCardResolver;
        this.props = props;
    }

    public record ChatRequest(String message) {}

    @PostMapping(
            value = "/chat",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<Map<String, Object>> chat(@RequestBody ChatRequest request) {
        String message = request.message() == null ? "" : request.message().trim();
        if (message.isEmpty()) {
            return Mono.error(
                    new ResponseStatusException(
                            HttpStatus.BAD_REQUEST, "message must not be blank"));
        }
        return service.ask(message)
                .map(
                        (ChatResult result) ->
                                Map.<String, Object>of(
                                        "answer", result.answer(),
                                        "traceId", result.traceId(),
                                        "elapsedMs", result.elapsedMs()))
                .onErrorMap(
                        TimeoutException.class,
                        e ->
                                new ResponseStatusException(
                                        HttpStatus.GATEWAY_TIMEOUT, "remote agent timed out"))
                .onErrorMap(
                        e -> !(e instanceof ResponseStatusException),
                        e ->
                                new ResponseStatusException(
                                        HttpStatus.BAD_GATEWAY,
                                        "remote agent call failed: " + e.getMessage()));
    }

    /** 卡片发现是阻塞调用（well-known HTTP 或 Nacos），放到 boundedElastic。 */
    @GetMapping(value = "/remote/card", produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<AgentCard> remoteCard() {
        return Mono.fromCallable(() -> agentCardResolver.getAgentCard(props.remoteAgentName()))
                .subscribeOn(Schedulers.boundedElastic());
    }
}
