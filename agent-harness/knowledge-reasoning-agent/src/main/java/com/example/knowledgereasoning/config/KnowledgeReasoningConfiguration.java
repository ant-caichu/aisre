package com.example.knowledgereasoning.config;

import com.example.knowledgereasoning.knowledge.loader.MarkdownKnowledgeLoader;
import com.example.knowledgereasoning.knowledge.model.KnowledgeChunk;
import com.example.knowledgereasoning.knowledge.prompt.RagPromptBuilder;
import com.example.knowledgereasoning.knowledge.retrieval.Bm25KeywordRetriever;
import com.example.knowledgereasoning.knowledge.retrieval.Retriever;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.model.Model;
import io.agentscope.core.state.JsonFileAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.MemoryConfig;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;

/** 语料、检索器、HarnessAgent 的装配。 */
@Configuration
public class KnowledgeReasoningConfiguration {

    /**
     * 从 classpath（或 file:）读取 Markdown 语料。资源按文件名排序，保证 chunk 顺序稳定。
     */
    @Bean
    public List<KnowledgeChunk> knowledgeChunks(
            KnowledgeReasoningProperties properties, ResourcePatternResolver resolver)
            throws IOException {
        Resource[] resources = resolver.getResources(properties.corpusLocation());
        if (resources.length == 0) {
            throw new IllegalStateException(
                    "no knowledge corpus found at " + properties.corpusLocation());
        }
        Arrays.sort(
                resources,
                Comparator.comparing(
                        resource -> resource.getFilename() == null ? "" : resource.getFilename()));

        Map<String, String> sources = new LinkedHashMap<>();
        for (Resource resource : resources) {
            String filename = resource.getFilename();
            if (filename == null) {
                throw new IllegalStateException("knowledge resource has no filename: " + resource);
            }
            try (InputStream in = resource.getInputStream()) {
                sources.put(
                        "knowledge/" + filename,
                        new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return new MarkdownKnowledgeLoader().parseAll(sources);
    }

    @Bean
    public Retriever knowledgeRetriever(
            List<KnowledgeChunk> chunks, KnowledgeReasoningProperties properties) {
        return new Bm25KeywordRetriever(chunks, properties.minScore());
    }

    @Bean
    public RagPromptBuilder ragPromptBuilder() {
        return new RagPromptBuilder();
    }

    /**
     * HarnessAgent 只负责推理与会话状态；知识来自应用层检索，因此关闭 shell/web/filesystem 工具，
     * 避免模型绕过检索直接翻工作区。
     */
    @Bean(destroyMethod = "close")
    public HarnessAgent knowledgeReasoningAgent(
            Model model, KnowledgeReasoningProperties properties) throws IOException {
        Path workspace = Path.of(properties.workspaceDir());
        Path state = Path.of(properties.stateDir());
        Files.createDirectories(workspace);
        Files.createDirectories(state);

        return HarnessAgent.builder()
                .name("knowledge-reasoning-agent")
                .description("应用层 RAG 知识推理演示")
                .sysPrompt(properties.sysPrompt())
                .model(model)
                .toolkit(new Toolkit())
                .workspace(workspace)
                .stateStore(new JsonFileAgentStateStore(state))
                .memory(MemoryConfig.defaults())
                .maxIters(properties.maxInters())
                .disableShellTool()
                .disableWebTools()
                .disableFilesystemTools()
                .build();
    }

    /** SSE 事件序列化用 fasterxml Jackson 2；Boot 4 自动装配的是 Jackson 3。 */
    @Bean
    public ObjectMapper knowledgeReasoningJsonMapper() {
        return new ObjectMapper();
    }
}
