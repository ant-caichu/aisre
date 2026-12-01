package com.example.sandboxagent.sandbox;

/**
 * 一条沙箱事件。字段刻意保持扁平，方便 SSE/JSON 与前端时间线直接消费。
 *
 * @param seq 进程内自增序号，前端用它去重/排序
 * @param at 事件时间（epoch millis）
 * @param type 事件类型
 * @param sessionId Agent 会话 ID（创建阶段尚不知道时为空）
 * @param sandboxId OpenSandbox 远端沙箱 ID
 * @param command 命令全文（仅 EXEC 类事件，已截断到 500 字符）
 * @param exitCode 退出码（仅 EXEC）
 * @param durationMs 耗时（EXEC/创建/快照）
 * @param message 人类可读说明
 * @param output stdout/stderr 预览（已截断）
 */
public record SandboxEvent(
        long seq,
        long at,
        SandboxEventType type,
        String sessionId,
        String sandboxId,
        String command,
        Integer exitCode,
        Long durationMs,
        String message,
        String output) {}
