package com.example.skillagent.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** skill-agent.* 配置: Nacos 连接、技能名单、缓存、seed、agent 参数。 */
@ConfigurationProperties(prefix = "skill-agent")
public record SkillAgentProperties(
        Nacos nacos,
        @DefaultValue({"my-test-skill"}) List<String> skillNames,
        @DefaultValue("60") long cacheTtlSeconds,
        Seed seed,
        @DefaultValue("10") int maxIters,
        @DefaultValue("./data/sessions") String stateDir,
        @DefaultValue("你是技能增强助理。") String sysPrompt,
        @DefaultValue("./data/skills") String skillWorkDir) {

    public record Nacos(
            @DefaultValue("127.0.0.1:8848") String serverAddr,
            @DefaultValue("") String namespace,
            @DefaultValue("nacos") String username,
            @DefaultValue("") String password) {}

    public record Seed(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("invoice-formatter") String skillName) {}
}
