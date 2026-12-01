package com.example.multiagent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** multi-agent.* 配置(默认值兜底, 同前作规范)。 */
@ConfigurationProperties(prefix = "multi-agent")
public record MultiAgentProperties(
        @DefaultValue("12") int maxIntersMain,
        @DefaultValue("6") int maxIntersSearcher,
        @DefaultValue("./data/sessions") String stateDir,
        @DefaultValue("./data/reports") String reportDir,
        @DefaultValue("你是协调者, 指挥子代理协作。") String mainPrompt,
        @DefaultValue("你是检索员。") String searcherPrompt,
        @DefaultValue("你是写作员。") String writerPrompt,
        @DefaultValue("你是审查员。") String reviewerPrompt) {}
