package com.example.plact.web;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * plact SSE 载荷: 计划层事件(plan / step_started / step_finished / summary / done / error)
 * 加步内 ReAct 循环事件(thought / action / observation / answer / limit), 用 stepId 与 round 关联。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PlactEvent(
        String type,
        String phase,
        Integer stepId,
        Integer round,
        String toolName,
        String toolArgs,
        String resultState,
        Object plan,
        String text) {

    static PlactEvent plan(Object planJson) {
        return new PlactEvent("PLAN", "PLAN", null, null, null, null, null, planJson, null);
    }

    static PlactEvent stepStarted(int stepId, String title) {
        return new PlactEvent("STEP_STARTED", "PLAN", stepId, null, null, null, null, null, title);
    }

    static PlactEvent stepFinished(int stepId, String result) {
        return new PlactEvent(
                "STEP_FINISHED", "PLAN", stepId, null, null, null, null, null, result);
    }

    static PlactEvent summary(String text) {
        return new PlactEvent("SUMMARY", "ANSWER", null, null, null, null, null, null, text);
    }

    static PlactEvent done() {
        return new PlactEvent("DONE", null, null, null, null, null, null, null, null);
    }

    static PlactEvent limit(int stepId, String text) {
        return new PlactEvent("EXCEED_MAX_ITERS", null, stepId, null, null, null, null, null, text);
    }

    static PlactEvent error(String text) {
        return new PlactEvent("STREAM_ERROR", null, null, null, null, null, null, null, text);
    }
}
