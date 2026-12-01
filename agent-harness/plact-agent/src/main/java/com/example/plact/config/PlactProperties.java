package com.example.plact.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** plact.* 配置(默认值兜底, 避免审查 B11 类问题在本模块重演)。 */
@ConfigurationProperties(prefix = "plact")
public record PlactProperties(
        @DefaultValue("8") int maxStepInters,
        @DefaultValue("./data/sessions") String stateDir,
        @DefaultValue("./data/plans") String planDir,
        @DefaultValue("你是任务规划专家, 只输出 JSON 计划。") String plannerPrompt,
        @DefaultValue("你是执行器, 只完成当前指定的步骤并总结结果。") String executorPrompt) {}
