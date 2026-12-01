package com.example.plact.model;

/**
 * 计划生命周期状态机:
 *
 * <pre>
 * AWAITING_APPROVAL --(revise, 自环)--> AWAITING_APPROVAL
 *                   --(approve)-------> RUNNING --(全部完成)--> DONE
 *                   --(reject)--------> REJECTED      --(任一步失败)--> FAILED
 * </pre>
 */
public enum PlanStatus {
    AWAITING_APPROVAL,
    RUNNING,
    DONE,
    FAILED,
    REJECTED
}
