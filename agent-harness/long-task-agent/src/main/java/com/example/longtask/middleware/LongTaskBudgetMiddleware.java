package com.example.longtask.middleware;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ReasoningInput;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

/**
 * 长任务护栏：每次运行（onAgent）重置一个按会话计数的模型调用预算，超过即终止本次运行。
 *
 * <p>为什么需要：长任务最贵的失败模式是"模型开始原地打转"——反复调工具、上下文越滚越大。
 * 框架的 {@code maxInters} 限制单次推理轮数；这里再加一层按会话的模型调用总量，避免
 * 多轮 call 把预算吃光。预算耗尽时返回 error 事件，由上层 SSE 透出，状态仍已落盘，
 * 用户下次可以带着更明确的指令继续。
 */
public class LongTaskBudgetMiddleware implements MiddlewareBase {

    private static final Logger log = LoggerFactory.getLogger(LongTaskBudgetMiddleware.class);

    private final int maxModelCallsPerRun;
    private final ConcurrentHashMap<String, AtomicInteger> calls = new ConcurrentHashMap<>();

    public LongTaskBudgetMiddleware(int maxModelCallsPerRun) {
        this.maxModelCallsPerRun = Math.max(1, maxModelCallsPerRun);
    }

    @Override
    public Flux<AgentEvent> onAgent(
            Agent agent,
            RuntimeContext ctx,
            AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        calls.put(key(ctx), new AtomicInteger());
        return next.apply(input);
    }

    @Override
    public Flux<AgentEvent> onReasoning(
            Agent agent,
            RuntimeContext ctx,
            ReasoningInput input,
            Function<ReasoningInput, Flux<AgentEvent>> next) {
        int count =
                calls.computeIfAbsent(key(ctx), k -> new AtomicInteger()).incrementAndGet();
        if (count > maxModelCallsPerRun) {
            log.warn(
                    "[budget] session={} exceeded model call budget {}/{}",
                    ctx.getSessionId(),
                    count,
                    maxModelCallsPerRun);
            return Flux.error(
                    new IllegalStateException(
                            "模型调用预算耗尽 (" + count + "/" + maxModelCallsPerRun
                                    + ")。长任务已保存状态，可补充更明确的指令后继续。"));
        }
        log.info(
                "[budget] session={} model call {}/{}",
                ctx.getSessionId(),
                count,
                maxModelCallsPerRun);
        return next.apply(input);
    }

    private static String key(RuntimeContext ctx) {
        return (ctx.getUserId() == null ? "" : ctx.getUserId())
                + "|"
                + (ctx.getSessionId() == null ? "" : ctx.getSessionId());
    }
}
