package com.example.knowledgegraph.config;

import com.example.knowledgegraph.corpus.CorpusDocument;
import com.example.knowledgegraph.corpus.MarkdownCorpusLoader;
import com.example.knowledgegraph.graph.extract.EntityDictionary;
import com.example.knowledgegraph.graph.extract.GraphExtractionService;
import com.example.knowledgegraph.graph.extract.LlmGraphExtractor;
import com.example.knowledgegraph.graph.extract.RuleGraphExtractor;
import com.example.knowledgegraph.graph.model.KnowledgeGraph;
import com.example.knowledgegraph.graph.prompt.GraphPromptBuilder;
import com.example.knowledgegraph.graph.query.EntityLinker;
import com.example.knowledgegraph.graph.query.GraphQueryService;
import com.example.knowledgegraph.graph.store.GraphBuilder;
import com.example.knowledgegraph.graph.store.GraphStore;
import com.example.knowledgegraph.reasoning.KnowledgeGraphReasoningService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;

/** 语料、抽取、图、查询与 HarnessAgent 的装配。 */
@Configuration
public class KnowledgeGraphConfiguration {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeGraphConfiguration.class);

    @Bean
    public List<CorpusDocument> corpusDocuments(
            KnowledgeGraphProperties properties, ResourcePatternResolver resolver)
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
                throw new IllegalStateException("corpus resource has no filename: " + resource);
            }
            try (InputStream in = resource.getInputStream()) {
                sources.put(
                        "knowledge/" + filename,
                        new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return new MarkdownCorpusLoader().parseAll(sources);
    }

    @Bean
    public EntityDictionary entityDictionary() {
        return EntityDictionary.defaults();
    }

    @Bean
    public RuleGraphExtractor ruleGraphExtractor(EntityDictionary dictionary) {
        return new RuleGraphExtractor(dictionary);
    }

    @Bean
    public GraphBuilder graphBuilder() {
        return new GraphBuilder();
    }

    @Bean
    public LlmGraphExtractor llmGraphExtractor(
            ReActAgent graphExtractionAgent,
            ObjectMapper knowledgeGraphJsonMapper,
            KnowledgeGraphProperties properties) {
        return new LlmGraphExtractor(
                graphExtractionAgent, knowledgeGraphJsonMapper, properties.extractionTimeoutSeconds());
    }

    @Bean
    public GraphExtractionService graphExtractionService(
            RuleGraphExtractor ruleExtractor,
            LlmGraphExtractor llmGraphExtractor,
            GraphBuilder graphBuilder,
            ObjectMapper knowledgeGraphJsonMapper,
            KnowledgeGraphProperties properties,
            @Value("${agentscope.dashscope.api-key:}") String apiKey) {
        boolean llmAvailable =
                apiKey != null
                        && !apiKey.isBlank()
                        && !"not-configured".equals(apiKey.trim());
        return new GraphExtractionService(
                ruleExtractor,
                llmGraphExtractor,
                graphBuilder,
                knowledgeGraphJsonMapper,
                Path.of(properties.graphCacheFile()),
                properties.extractionMode(),
                llmAvailable);
    }

    @Bean
    public GraphStore graphStore(
            GraphExtractionService extractionService, List<CorpusDocument> documents) {
        // 先同步构建规则图：纯本地计算，保证端口绑定后页面与 /api/graph 立即可用
        KnowledgeGraph graph = extractionService.buildRuleGraph(documents);
        log.info(
                "rule graph seed ready: entities={} relations={}",
                graph.entityCount(),
                graph.relationCount());
        return new GraphStore(graph);
    }

    @Bean(destroyMethod = "close")
    public GraphInitializer graphInitializer(
            GraphExtractionService extractionService,
            GraphStore graphStore,
            List<CorpusDocument> documents) {
        return new GraphInitializer(extractionService, graphStore, documents);
    }

    @Bean
    public EntityLinker entityLinker(GraphStore graphStore) {
        return new EntityLinker(graphStore);
    }

    @Bean
    public GraphQueryService graphQueryService(
            GraphStore graphStore, EntityLinker entityLinker) {
        return new GraphQueryService(graphStore, entityLinker);
    }

    @Bean
    public GraphPromptBuilder graphPromptBuilder() {
        return new GraphPromptBuilder();
    }

    @Bean
    public KnowledgeGraphReasoningService knowledgeGraphReasoningService(
            GraphQueryService queryService,
            GraphPromptBuilder promptBuilder,
            HarnessAgent knowledgeGraphAgent,
            KnowledgeGraphProperties properties) {
        return new KnowledgeGraphReasoningService(
                queryService,
                promptBuilder,
                knowledgeGraphAgent,
                properties.maxSeeds(),
                properties.maxNodes(),
                properties.maxEdges(),
                properties.maxPaths());
    }

    @Bean(destroyMethod = "close")
    public HarnessAgent knowledgeGraphAgent(
            Model model, KnowledgeGraphProperties properties) throws IOException {
        Path workspace = Path.of(properties.workspaceDir());
        Path state = Path.of(properties.stateDir());
        Files.createDirectories(workspace);
        Files.createDirectories(state);

        return HarnessAgent.builder()
                .name("knowledge-graph-agent")
                .description("知识图谱查询 + 大模型推理演示")
                .sysPrompt(properties.sysPrompt())
                .model(model)
                .toolkit(new Toolkit())
                .workspace(workspace)
                .stateStore(new JsonFileAgentStateStore(state))
                .memory(MemoryConfig.defaults())
                .maxIters(properties.maxIters())
                .disableShellTool()
                .disableWebTools()
                .disableFilesystemTools()
                .build();
    }
}
