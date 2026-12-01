package com.example.sandboxagent.web;

import com.example.sandboxagent.config.SandboxOtelProperties;
import com.example.sandboxagent.telemetry.ChatTracing;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.UserMessage;
import io.agentscope.harness.agent.HarnessAgent;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Context;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 一次对话 = 一次带 (userId, sessionId) 的 HarnessAgent 运行。
 *
 * <p>调用方不需要手动建沙箱：SandboxLifecycleMiddleware 在 agent 执行前 acquire/start，
 * 执行后 stop 打快照并 shutdown 远端容器。同一 sessionId 的下一轮会从 AgentStateStore
 * 恢复 sandbox 状态，再用快照把 /workspace 恢复出来。
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private final HarnessAgent agent;
    private final ObjectMapper json;
    private final SandboxOtelProperties otelProperties;

    public ChatService(
            HarnessAgent agent,
            @Qualifier("sandboxJsonMapper") ObjectMapper json,
            SandboxOtelProperties otelProperties) {
        this.agent = agent;
        this.json = json;
        this.otelProperties = otelProperties;
    }

    public Flux<ServerSentEvent<String>> stream(String userId, String sessionId, String message) {
        RuntimeContext ctx =
                RuntimeContext.builder().userId(userId).sessionId(sessionId).build();
        CodeLoopSseMapper mapper = new CodeLoopSseMapper(sessionId, json);
        Flux<ServerSentEvent<String>> mapped =
                agent.streamEvents(new UserMessage(message), ctx).concatMap(mapper::map);

        Flux<ServerSentEvent<String>> traced = mapped;
        if (otelProperties.enabled()) {
            Span span =
                    ChatTracing.start(
                            "chat.stream",
                            Map.of("session.id", sessionId, "user.id", userId));
            traced = ChatTracing.withSpan(mapped, span, Context.current().with(span));
        }
        return traced.onErrorResume(
                err -> {
                    log.error("[session={}] agent stream failed", sessionId, err);
                    return Flux.just(mapper.errorEvent(err));
                });
    }

    public Mono<String> ask(String userId, String sessionId, String message) {
        RuntimeContext ctx =
                RuntimeContext.builder().userId(userId).sessionId(sessionId).build();
        List<Msg> msgs = List.of(new UserMessage(message));
        Mono<String> answer = agent.call(msgs, ctx).map(Msg::getTextContent);
        if (!otelProperties.enabled()) {
            return answer;
        }
        Span span =
                ChatTracing.start(
                        "chat.ask", Map.of("session.id", sessionId, "user.id", userId));
        return ChatTracing.withSpan(answer, span, Context.current().with(span));
    }
}
