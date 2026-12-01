package com.example.knowledgereasoning.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * knowledge-reasoning.* 配置。
 *
 * <p>带 {@link DefaultValue} 兜底：删配置项时失败模式可预期，而不是启动期 NPE 或 0 条检索。
 */
@ConfigurationProperties(prefix = "knowledge-reasoning")
public record KnowledgeReasoningProperties(
        @DefaultValue("classpath*:knowledge/*.md") String corpusLocation,
        @DefaultValue("3") int topK,
        @DefaultValue("0.0") double minScore,
        @DefaultValue("./data/knowledge-reasoning/workspace") String workspaceDir,
        @DefaultValue("./data/knowledge-reasoning/state") String stateDir,
        @DefaultValue("6") int maxInters,
        @DefaultValue(
                        "你是电商平台规则知识助手。只能依据 <retrieved_knowledge> 中的内容回答；"
                                + "如果其中没有答案，明确说“知识库中没有相关规定”，不要编造。"
                                + "在相关句子后用 [1]、[2] 标注来源编号。回答用中文，简洁。")
                String sysPrompt) {}
