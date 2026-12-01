package com.example.reactagent.middleware;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ReasoningInput;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

/**
 * 用 2.0 的 Middleware 切面(替代已废弃的 Hook)在服务端日志打一份人类可读的 loop 轨迹:
 *
 * <pre>
 * [ReAct][session=demo-1] 第1轮 思考(reasoning)开始 | 上下文2条消息
 * [ReAct][session=demo-1] 第1轮 思考结束
 * [ReAct][session=demo-1] 行动(执行工具): find_orders
 * [ReAct][session=demo-1] 观察(工具结果): tool=find_orders state=SUCCESS
 * [ReAct][session=demo-1] 第2轮 思考(reasoning)开始 | 上下文4条消息
 * ...
 * </pre>
 *
 * <p>这里也是未来加鉴权、审计、计费、结果脱敏的标准挂点——要<b>改写</b>进入模型的消息或工具调用,
 * 需重建 ReasoningInput/ActingInput 后传给 next(仅包装返回 Flux 只能旁路观测)。
 *
 * <p>对账注意: maxInters 触发的收尾总结轮不走 onReasoning 但会发 MODEL_CALL_START,
 * 因此本日志的"轮次"与 SSE 事件的 round 可能差 1, 不要拿两边严格对齐。
 */
public class ReactLoopTraceMiddleware implements MiddlewareBase {

    private static final Logger log = LoggerFactory.getLogger(ReactLoopTraceMiddleware.class);

    /** 每会话的推理轮次计数, onAgent 结束时清理 */
    private final ConcurrentMap<String, AtomicInteger> roundBySession = new ConcurrentHashMap<>();

    /** 与框架槽位键 (userId, sessionId) 对齐(ReActAgent.slotKey); sessionId 允许为 null 时兜底 */
    private static String slotKey(RuntimeContext ctx) {
        String uid = ctx.getUserId() == null ? "__anon__" : ctx.getUserId();
        String sid = ctx.getSessionId() == null ? "__default__" : ctx.getSessionId();
        return uid + "/" + sid;
    }

    @Override
    public Flux<AgentEvent> onAgent(
            Agent agent,
            RuntimeContext ctx,
            AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        return next.apply(input).doFinally(sig -> roundBySession.remove(slotKey(ctx)));
    }

    @Override
    public Flux<AgentEvent> onReasoning(
            Agent agent,
            RuntimeContext ctx,
            ReasoningInput input,
            Function<ReasoningInput, Flux<AgentEvent>> next) {
        String sid = ctx.getSessionId();
        int round =
                roundBySession
                        .computeIfAbsent(slotKey(ctx), k -> new AtomicInteger())
                        .incrementAndGet();
        int msgCount = input.messages() == null ? 0 : input.messages().size();
        log.info("[ReAct][session={}] 第{}轮 思考(reasoning)开始 | 上下文{}条消息", sid, round, msgCount);
        return next.apply(input)
                .doOnComplete(() -> log.info("[ReAct][session={}] 第{}轮 思考结束", sid, round))
                .doOnError(
                        err ->
                                log.warn(
                                        "[ReAct][session={}] 第{}轮 思考失败: {}",
                                        sid,
                                        round,
                                        err.toString()));
    }

    @Override
    public Flux<AgentEvent> onActing(
            Agent agent,
            RuntimeContext ctx,
            ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next) {
        String sid = ctx.getSessionId();
        String toolNames =
                input.toolCalls().stream()
                        .map(ToolUseBlock::getName)
                        .collect(Collectors.joining(", "));
        log.info("[ReAct][session={}] 行动(执行工具): {}", sid, toolNames);
        return next.apply(input)
                .doOnNext(
                        event -> {
                            if (event instanceof ToolResultEndEvent result) {
                                log.info(
                                        "[ReAct][session={}] 观察(工具结果): tool={} state={}",
                                        sid,
                                        result.getToolCallName(),
                                        result.getState());
                            }
                        });
    }
}
