package com.example.sandboxagent.web;

/**
 * SSE 载荷：把 AgentEvent 归一成一个前端可直接渲染的结构。
 *
 * @param type 原始 AgentEvent 类型
 * @param phase THINK/THOUGHT/ACTION/OBSERVATION/ANSWER，便于前端分色
 * @param round 第几轮模型调用
 * @param sessionId 服务端回传的会话 ID（框架的 AgentStartEvent 里为 null）
 * @param toolName 工具名
 * @param toolArgs 工具入参 JSON（TOOL_CALL_END）
 * @param resultState 工具结果状态（SUCCESS/ERROR/...）
 * @param text 思维链/回答/结果文本
 */
public record LoopEvent(
        String type,
        String phase,
        Integer round,
        String sessionId,
        String toolName,
        String toolArgs,
        String resultState,
        String text) {}
