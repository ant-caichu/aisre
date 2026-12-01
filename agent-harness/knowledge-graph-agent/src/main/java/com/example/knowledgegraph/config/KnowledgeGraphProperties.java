package com.example.knowledgegraph.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** knowledge-graph.* 配置。 */
@ConfigurationProperties(prefix = "knowledge-graph")
public record KnowledgeGraphProperties(
        @DefaultValue("classpath*:knowledge/*.md") String corpusLocation,
        @DefaultValue("auto") String extractionMode,
        @DefaultValue("./data/knowledge-graph/graph.json") String graphCacheFile,
        @DefaultValue("2") int maxHops,
        @DefaultValue("3") int maxSeeds,
        @DefaultValue("30") int maxNodes,
        @DefaultValue("60") int maxEdges,
        @DefaultValue("10") int maxPaths,
        @DefaultValue("60") int extractionTimeoutSeconds,
        @DefaultValue("./data/knowledge-graph/workspace") String workspaceDir,
        @DefaultValue("./data/knowledge-graph/state") String stateDir,
        @DefaultValue("6") int maxIters,
        @DefaultValue(
                        "你是电商平台规则知识图谱助手。只能依据 <knowledge_graph> 中的实体、关系和路径回答；"
                                + "如果其中没有答案，明确说“知识图谱中没有相关规定”，不要编造。"
                                + "在相关句子后用 [1]、[2] 标注关系编号。回答用中文，简洁。")
                String sysPrompt) {}
