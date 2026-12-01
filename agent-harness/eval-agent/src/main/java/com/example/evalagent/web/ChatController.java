package com.example.evalagent.web;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

/**
 * eval-agent 的 API 对话入口(形态对齐 skill-agent ChatController 的同步 ask)。
 *
 * <p>与批处理评测(eval profile 自动跑 dataset)互补: 这里单条调用同样会经过双中间件,
 * invoke_agent/chat/execute_tool span 照常导出到 OpenTelemetry, 只是不带 eval.run.id
 * (RunId 缺省时 EvalTraceMiddleware 跳过该属性), 评测报表按 run id 过滤互不污染。
 *
 * <p>无跨请求记忆(agent 未配 stateStore, 同 skill-agent 语义不同): sessionId 仅作
 * 会话维度的观测归属键, 每次请求都是独立一轮。
 *
 * <pre>
 * curl -s -X POST localhost:8885/api/chat -H 'Content-Type: application/json' \
 *   -d '{"sessionId":"demo-1","message":"客户C001的订单到哪了?"}'
 * </pre>
 */
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private static final Pattern SESSION_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final ReActAgent evalAgent;

    public ChatController(ReActAgent evalAgent) {
        this.evalAgent = evalAgent;
    }

    public record ChatRequest(String sessionId, String message) {}

    /** 阻塞式对话, 只返回最终答案。 */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public Mono<Map<String, Object>> ask(@RequestBody ChatRequest request) {
        String sessionId = resolveSessionId(request);
        String message = requireMessage(request);
        RuntimeContext ctx =
                RuntimeContext.builder().sessionId(sessionId).userId("api-caller").build();
        return evalAgent.call(message, ctx)
                .map(
                        msg -> {
                            String text = msg.getTextContent();
                            return Map.<String, Object>of(
                                    "sessionId",
                                    sessionId,
                                    "answer",
                                    text == null ? "" : text);
                        });
    }

    private static String resolveSessionId(ChatRequest request) {
        String sid = request.sessionId();
        if (sid == null || sid.isBlank()) {
            return UUID.randomUUID().toString();
        }
        sid = sid.trim();
        if (!SESSION_ID.matcher(sid).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "sessionId must match [A-Za-z0-9_-]{1,64}");
        }
        return sid;
    }

    private static String requireMessage(ChatRequest request) {
        String msg = request.message();
        if (msg == null || msg.isBlank()) {
            // WebFlux 下普通异常一律兜底 500, 必须用 ResponseStatusException 才是 400
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "message must not be blank");
        }
        return msg.trim();
    }
}
