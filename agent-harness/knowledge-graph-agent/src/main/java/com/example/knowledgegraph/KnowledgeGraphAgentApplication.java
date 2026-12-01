package com.example.knowledgegraph;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * knowledge-graph-agent 演示应用。
 *
 * <p>应用层知识图谱：从语料抽取实体/关系 → 内存邻接表建图 → 实体链接 + 1-2 跳子图查询
 * → 子图序列化进 prompt → HarnessAgent 推理。图数据库、向量检索都不在本模块范围内。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class KnowledgeGraphAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(KnowledgeGraphAgentApplication.class, args);
    }
}
