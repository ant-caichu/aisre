package com.example.plact.web;

import com.example.plact.exec.PlanExecutionService;
import com.example.plact.model.Plan;
import com.example.plact.model.PlanSession;
import com.example.plact.model.PlanStatus;
import com.example.plact.plan.PlanRegistry;
import com.example.plact.plan.PlactException;
import com.example.plact.plan.PlannerService;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * 计划生命周期五个端点。人在环节: POST /api/plans 产计划 → (GET 审阅 / POST revise 修订)
 * → POST approve 才开始执行(SSE 直播) 或 POST reject 拒绝。
 *
 * <p>planner 调用是阻塞的(多次 LLM 往返), 一律调度到 boundedElastic, 不占 Netty 事件循环;
 * revise/approve/reject 用 synchronized(session) 让状态检查与跃迁原子化(单 JVM 足够)。
 */
@RestController
@RequestMapping("/api/plans")
public class PlactController {

    public record CreatePlanRequest(String goal) {}

    public record ReviseRequest(String feedback) {}

    private final PlannerService planner;
    private final PlanExecutionService execution;
    private final PlanRegistry registry;

    public PlactController(
            PlannerService planner, PlanExecutionService execution, PlanRegistry registry) {
        this.planner = planner;
        this.execution = execution;
        this.registry = registry;
    }

    /** 生成计划(同步等待 planner, 通常 3-10s), 返回 planId 供后续审阅/批准。 */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public Mono<Map<String, Object>> create(@RequestBody CreatePlanRequest request) {
        if (request.goal() == null || request.goal().isBlank()) {
            return Mono.error(
                    new ResponseStatusException(HttpStatus.BAD_REQUEST, "goal must not be blank"));
        }
        String goal = request.goal().trim();
        String planId = UUID.randomUUID().toString();
        return Mono.fromCallable(
                        () -> {
                            Plan plan = planner.generate(planId, goal);
                            PlanSession session = registry.register(new PlanSession(planId, goal, plan));
                            return snapshot(session);
                        })
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(
                        PlactException.class,
                        e ->
                                Mono.error(
                                        new ResponseStatusException(
                                                HttpStatus.BAD_GATEWAY,
                                                "计划生成失败: " + e.getMessage(),
                                                e)));
    }

    @GetMapping("/{planId}")
    public Mono<Map<String, Object>> get(@PathVariable String planId) {
        return Mono.fromSupplier(() -> snapshot(require(planId)));
    }

    /** 带反馈修订(仅待批准状态可用), planner 同会话继续, 输出新完整计划。 */
    @PostMapping("/{planId}/revise")
    public Mono<Map<String, Object>> revise(
            @PathVariable String planId, @RequestBody ReviseRequest request) {
        PlanSession session = require(planId);
        if (request.feedback() == null || request.feedback().isBlank()) {
            return Mono.error(
                    new ResponseStatusException(HttpStatus.BAD_REQUEST, "feedback must not be blank"));
        }
        return Mono.fromCallable(
                        () -> {
                            synchronized (session) {
                                requireAwaitingApproval(session);
                                Plan revised =
                                        planner.revise(planId, session.goal(), request.feedback().trim());
                                session.replacePlan(revised);
                                registry.dump(session);
                                return snapshot(session);
                            }
                        })
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(
                        PlactException.class,
                        e ->
                                Mono.error(
                                        new ResponseStatusException(
                                                HttpStatus.BAD_GATEWAY, "修订失败: " + e.getMessage(), e)));
    }

    /**
     * 批准并开始执行 → SSE 流(plan/step/thought/action/observation/summary/done)。
     * CAS 防重复批准: 第二次 approve 得到 409。
     */
    @PostMapping(value = "/{planId}/approve", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> approve(@PathVariable String planId) {
        PlanSession session = require(planId);
        synchronized (session) {
            if (!session.status().equals(PlanStatus.AWAITING_APPROVAL)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "plan is " + session.status() + ", only AWAITING_APPROVAL can be approved");
            }
            session.requireTransition(PlanStatus.AWAITING_APPROVAL, PlanStatus.RUNNING);
        }
        return execution.run(session);
    }

    /** 拒绝: 仅待批准状态可拒绝, 拒绝后计划留档不可再批准。 */
    @PostMapping("/{planId}/reject")
    public Mono<Map<String, Object>> reject(@PathVariable String planId) {
        PlanSession session = require(planId);
        synchronized (session) {
            requireAwaitingApproval(session);
            session.requireTransition(PlanStatus.AWAITING_APPROVAL, PlanStatus.REJECTED);
            registry.dump(session);
            return Mono.just(snapshot(session));
        }
    }

    // ---------- helpers ----------

    private PlanSession require(String planId) {
        PlanSession session = registry.get(planId);
        if (session == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no such plan: " + planId);
        }
        return session;
    }

    private static void requireAwaitingApproval(PlanSession session) {
        if (session.status() != PlanStatus.AWAITING_APPROVAL) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "plan is " + session.status() + ", revise/reject only before approval");
        }
    }

    private static Map<String, Object> snapshot(PlanSession session) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("planId", session.planId());
        out.put("goal", session.goal());
        out.put("status", session.status().name());
        out.put("plan", session.plan());
        out.put("stepResults", session.stepResults());
        if (!session.failureNotes().isEmpty()) {
            out.put("failureNotes", session.failureNotes());
        }
        return out;
    }
}
