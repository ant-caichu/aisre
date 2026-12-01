package com.example.longtask.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * long-task-agent 配置。所有字段都有默认值，缺省 YAML 也能启动。
 *
 * <p>{@code stateDir} 是 AgentState 的落盘根目录（按 (userId, sessionId) 分槽），
 * {@code workspaceDir} 是 Harness 的 workspace（AGENTS.md / plans / artifacts / reports / memory）。
 * 两者分开是框架的刻意设计：状态是恢复 workspace 的前提，不能混在 workspace 里。
 */
@ConfigurationProperties(prefix = "long-task-agent")
public record LongTaskAgentProperties(
        @DefaultValue("./data/state") String stateDir,
        @DefaultValue("./data/workspace") String workspaceDir,
        @DefaultValue("plans") String planDir,
        @DefaultValue("30") int maxInters,
        @DefaultValue("2") int maxRetries,
        @DefaultValue("40") int modelCallBudget,
        @DefaultValue("8") int stageDelaySeconds,
        @DefaultValue("16") int compactionTriggerMessages,
        @DefaultValue("4") int compactionKeepMessages,
        @DefaultValue("6000") int evictionMaxChars,
        @DefaultValue("true") boolean otelEnabled,
        @DefaultValue("true") boolean otelConsoleEnabled,
        @DefaultValue("false") boolean otelExportEnabled,
        @DefaultValue("http://localhost:4318/v1/traces") String otelEndpoint,
        @DefaultValue("long-task-agent") String otelServiceName,
        @DefaultValue(
                        "你是长任务数据分析师。多阶段任务必须先只读调研并写计划，plan_exit 等人工批准；"
                                + "执行阶段用 run_analysis_stage 逐阶段推进，已完成的阶段不要重复执行；"
                                + "发布报告前必须经过人工审批。用中文简洁汇报进展。")
                String sysPrompt) {}
