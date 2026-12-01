package com.example.knowledgereasoning;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * knowledge-reasoning-agent 演示应用。
 *
 * <p>知识检索在应用层完成（Markdown 语料 → BM25 → 带来源 prompt），
 * 推理交给 HarnessAgent；它只负责会话状态、记忆与推理循环，不负责检索。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class KnowledgeReasoningAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(KnowledgeReasoningAgentApplication.class, args);
    }
}
