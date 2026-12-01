package com.example.skillagent.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.UserMessage;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 会话服务: 把 HTTP 请求翻译成一次带 sessionId 的 agent 运行。
 *
 * <p>持续对话的机制在框架侧: agent 按 (userId, sessionId) 槽位从 stateStore 恢复 AgentState
 * (含完整消息上下文), 运行结束后写回——所以"记忆"跨请求、跨重启, 这里只需要传对 sessionId。
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private final ReActAgent agent;
    private final ObjectMapper objectMapper;

    public ChatService(ReActAgent agent, ObjectMapper objectMapper) {
        this.agent = agent;
        this.objectMapper = objectMapper;
    }

    /** 流式: 完整 ReAct 循环事件(思考/行动/观察/回答)经 SSE 推给调用方; 异常以 error 事件收尾 */
    public Flux<ServerSentEvent<String>> stream(String sessionId, String message) {
        RuntimeContext ctx = RuntimeContext.builder().sessionId(sessionId).build();
        LoopEventSseMapper mapper = new LoopEventSseMapper(sessionId, objectMapper);
        return agent.streamEvents(new UserMessage(message), ctx)
                .concatMap(mapper::map)
                // 框架错误终止时不发 AGENT_END(ReActAgent 的 notifyError 仅走 legacy hook),
                // 不接住的话 SSE 流静默掐断, 客户端无从感知
                .onErrorResume(
                        err -> {
                            log.error("[session={}] agent stream failed", sessionId, err);
                            return Flux.just(mapper.errorEvent(err));
                        });
    }

    /** 阻塞: 只要最终答案 */
    public Mono<String> ask(String sessionId, String message) {
        RuntimeContext ctx = RuntimeContext.builder().sessionId(sessionId).build();
        List<Msg> msgs = List.of(new UserMessage(message));
        return agent.call(msgs, ctx).map(Msg::getTextContent);
    }
}
