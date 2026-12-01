package com.example.reactagent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * react-agent.* 配置: 循环上限、会话状态目录、系统提示词。
 *
 * <p>带 @DefaultValue 兜底: max-iters 缺失会绑成 0(第一轮即熔断), state-dir 缺失会
 * Path.of(null) 启动期 NPE——默认值让删配置项的失败模式从"启动炸/行为怪"变成可预期。
 */
@ConfigurationProperties(prefix = "react-agent")
public record ReactAgentProperties(
        @DefaultValue("10") int maxInters,
        @DefaultValue("./data/sessions") String stateDir,
        @DefaultValue("你是一个会使用工具的助理, 用中文简洁回答。") String sysPrompt) {}
