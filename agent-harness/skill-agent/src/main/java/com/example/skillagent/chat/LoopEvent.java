package com.example.skillagent.chat;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * SSE data 载荷: 一条 ReAct 循环事件。
 *
 * @param type 原始 AgentEventType (AGENT_START/THINKING_BLOCK_DELTA/...)
 * @param phase 循环阶段标签: THINK | THOUGHT | ACTION | OBSERVATION | ANSWER
 * @param round 第几轮推理(从1开始, MODEL_CALL_START 时递增)
 * @param sessionId 会话ID(仅 start 事件携带)
 * @param toolName 工具名(ACTION/OBSERVATION)
 * @param toolArgs 工具入参 JSON(ACTION, 由 TOOL_CALL_DELTA 增量累积而成)
 * @param resultState 工具执行状态 SUCCESS/ERROR/...(OBSERVATION)
 * @param text 内容(思考增量/回答增量/工具结果全文/最终答案)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record LoopEvent(
        String type,
        String phase,
        Integer round,
        String sessionId,
        String toolName,
        String toolArgs,
        String resultState,
        String text) {}
