package com.example.knowledgegraph.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** LLM 抽取用的单轮 ReActAgent 与 Jackson 2 序列化。 */
@Configuration
public class GraphExtractionConfiguration {

    /** SSE / graph.json / 抽取 JSON 序列化使用 fasterxml Jackson 2。 */
    @Bean
    public ObjectMapper knowledgeGraphJsonMapper() {
        return new ObjectMapper();
    }

    @Bean
    public ReActAgent graphExtractionAgent(Model model) {
        return ReActAgent.builder()
                .name("graph-extractor")
                .description("从文档中抽取实体和关系的单轮抽取器")
                .sysPrompt("你是信息抽取器。只输出 JSON，不要解释、不要 markdown 围栏。")
                .model(model)
                .toolkit(new Toolkit())
                .maxIters(1)
                .build();
    }
}
