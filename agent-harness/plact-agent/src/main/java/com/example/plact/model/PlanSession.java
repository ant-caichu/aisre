package com.example.plact.model;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

/** 一个计划会话: 计划文本 + 状态机 + 各步执行结果(供 GET 快照与审计)。 */
public final class PlanSession {

    /** 状态跃迁失败(重复 approve/对 RUNNING 计划 revise 等)。 */
    public static class IllegalTransitionException extends RuntimeException {
        public IllegalTransitionException(String message) {
            super(message);
        }
    }

    private final String planId;
    private final String goal;
    private final long createdAt = System.currentTimeMillis();
    private final AtomicReference<PlanStatus> status =
            new AtomicReference<>(PlanStatus.AWAITING_APPROVAL);
    private volatile Plan plan;
    /** stepId → 执行器总结 */
    private final Map<Integer, String> stepResults = new ConcurrentHashMap<>();

    private final List<String> failureNotes = new CopyOnWriteArrayList<>();

    public PlanSession(String planId, String goal, Plan plan) {
        this.planId = planId;
        this.goal = goal;
        this.plan = plan;
    }

    public String planId() {
        return planId;
    }

    public String goal() {
        return goal;
    }

    public long createdAt() {
        return createdAt;
    }

    public Plan plan() {
        return plan;
    }

    public void replacePlan(Plan newPlan) {
        this.plan = newPlan;
    }

    public PlanStatus status() {
        return status.get();
    }

    /** CAS 状态跃迁; 失败抛 IllegalTransitionException。approve 用它防并发重复批准。 */
    public void requireTransition(PlanStatus from, PlanStatus to) {
        if (!status.compareAndSet(from, to)) {
            throw new IllegalTransitionException(
                    "plan " + planId + " status is " + status.get() + ", expected " + from);
        }
    }

    public void recordStepResult(int stepId, String summary) {
        stepResults.put(stepId, summary);
    }

    public Map<Integer, String> stepResults() {
        return Map.copyOf(stepResults);
    }

    public void addFailureNote(String note) {
        failureNotes.add(note);
    }

    public List<String> failureNotes() {
        return List.copyOf(failureNotes);
    }
}
