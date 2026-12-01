package com.example.plact.exec;

import com.example.plact.config.PlactProperties;
import com.example.plact.model.Plan;
import com.example.plact.model.PlanSession;
import com.example.plact.model.PlanStatus;
import com.example.plact.model.PlanStep;
import com.example.plact.web.PlactSseMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentResultEvent;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

/**
 * 已批准计划的执行编排: 步骤按序执行(步内是微型 ReAct, 事件流式透出), 全部完成后汇总。
 *
 * <p>失败策略(设计文档定案): 任一步异常即中止整单并转 FAILED——有副作用的场景宁停勿猜。
 * 要改成"失败跳过继续", 把 concatMap 里补一层 onErrorResume 即可。
 *
 * <p>执行记忆: 所有步骤共用 executor 的一个会话(planId), 前序步骤的观察结果自动留在
 * 后续步骤的上下文里, 不需要手工搬运。
 */
@Service
public class PlanExecutionService {

    private static final Logger log = LoggerFactory.getLogger(PlanExecutionService.class);

    private final ReActAgent executorAgent;
    private final ObjectMapper json;

    public PlanExecutionService(ReActAgent executorAgent, ObjectMapper json) {
        this.executorAgent = executorAgent;
        this.json = json;
    }

    /** 调用方负责在订阅前把状态 CAS 到 RUNNING(controller.approve 里完成)。 */
    public Flux<ServerSentEvent<String>> run(PlanSession session) {
        PlactSseMapper mapper = new PlactSseMapper(json);
        Flux<ServerSentEvent<String>> head = Flux.just(mapper.planEvent(session.plan()));
        Flux<ServerSentEvent<String>> steps =
                Flux.fromIterable(session.plan().steps())
                        .concatMap(step -> runStep(session, mapper, step));
        Flux<ServerSentEvent<String>> tail =
                Flux.defer(() -> synthesize(session, mapper));
        return Flux.concat(head, steps, tail)
                .onErrorResume(
                        err -> {
                            log.error("[plan:{}] execution failed", session.planId(), err);
                            session.addFailureNote(String.valueOf(err));
                            transitionQuietly(session, PlanStatus.RUNNING, PlanStatus.FAILED);
                            return Flux.just(mapper.errorEvent(err));
                        });
    }

    private Flux<ServerSentEvent<String>> runStep(
            PlanSession session, PlactSseMapper mapper, PlanStep step) {
        AtomicReference<String> stepResult = new AtomicReference<>("");
        return Flux.just(mapper.stepStarted(step))
                .concatWith(
                        executorAgent
                                .streamEvents(instruction(session, step), ctx(session))
                                .doOnNext(
                                        ev -> {
                                            if (ev instanceof AgentResultEvent r
                                                    && r.getResult() != null) {
                                                stepResult.set(r.getResult().getTextContent());
                                            }
                                        })
                                .concatMap(mapper::map))
                .concatWith(
                        Flux.defer(
                                () -> {
                                    String summary = stepResult.get();
                                    session.recordStepResult(step.id(), summary);
                                    log.info(
                                            "[plan:{}] step {} finished ({} chars)",
                                            session.planId(),
                                            step.id(),
                                            summary == null ? 0 : summary.length());
                                    return Flux.just(mapper.stepFinished(step, summary));
                                }));
    }

    private Flux<ServerSentEvent<String>> synthesize(
            PlanSession session, PlactSseMapper mapper) {
        String instruction =
                "计划的全部步骤已执行完毕。请基于会话中各步骤的结果, 面向用户输出一份最终汇总答复:"
                        + " 逐条对应原始目标给结论(带具体数据), 不要再调用工具。";
        return executorAgent
                .call(instruction, ctx(session))
                .flatMapMany(
                        msg -> {
                            transitionQuietly(session, PlanStatus.RUNNING, PlanStatus.DONE);
                            return Flux.just(
                                    mapper.summaryEvent(msg.getTextContent()), mapper.done());
                        });
    }

    private String instruction(PlanSession session, PlanStep step) {
        Plan plan = session.plan();
        String planText =
                plan.steps().stream()
                        .map(s -> "  第" + s.id() + "步 " + s.title() + ": " + s.detail())
                        .collect(Collectors.joining("\n"));
        return "总目标: "
                + session.goal()
                + "\n完整计划:\n"
                + planText
                + "\n\n现在只执行第 "
                + step.id()
                + " 步: "
                + step.title()
                + " —— "
                + step.detail()
                + "\n完成后用一段话总结你做了什么与关键结果。";
    }

    private static void transitionQuietly(PlanSession s, PlanStatus from, PlanStatus to) {
        try {
            s.requireTransition(from, to);
        } catch (PlanSession.IllegalTransitionException ignore) {
            // 已经处于终态(例如客户端可见的重复驱动), 不覆盖
        }
    }

    private static RuntimeContext ctx(PlanSession session) {
        return RuntimeContext.builder().sessionId(session.planId()).build();
    }
}
