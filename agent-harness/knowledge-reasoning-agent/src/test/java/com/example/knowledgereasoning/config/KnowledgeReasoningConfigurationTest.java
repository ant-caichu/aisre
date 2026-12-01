package com.example.knowledgereasoning.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.knowledgereasoning.knowledge.model.KnowledgeChunk;
import com.example.knowledgereasoning.knowledge.retrieval.Retriever;
import io.agentscope.core.model.Model;
import io.agentscope.extensions.model.dashscope.DashScopeChatModel;
import io.agentscope.harness.agent.HarnessAgent;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

class KnowledgeReasoningConfigurationTest {

    @TempDir Path temp;

    private final KnowledgeReasoningConfiguration configuration =
            new KnowledgeReasoningConfiguration();

    private KnowledgeReasoningProperties properties() {
        return new KnowledgeReasoningProperties(
                "classpath*:knowledge/*.md",
                3,
                0.0,
                temp.resolve("workspace").toString(),
                temp.resolve("state").toString(),
                6,
                "你是知识助手。");
    }

    @Test
    void loadsClasspathCorpusAndBuildsRetriever() throws IOException {
        KnowledgeReasoningProperties properties = properties();

        List<KnowledgeChunk> chunks =
                configuration.knowledgeChunks(
                        properties, new PathMatchingResourcePatternResolver());

        assertThat(chunks.stream().map(KnowledgeChunk::docId).distinct())
                .containsExactlyInAnyOrder(
                        "price-guard", "invoice", "return", "timeliness", "tracking");
        Retriever retriever = configuration.knowledgeRetriever(chunks, properties);
        assertThat(retriever.retrieve("保价丢件", 3).get(0).chunk().docId())
                .isEqualTo("price-guard");
    }

    @Test
    void buildsHarnessAgentWithWorkspaceAndStateStore() throws IOException {
        Model model =
                DashScopeChatModel.builder()
                        .apiKey("not-configured")
                        .modelName("qwen-plus")
                        .stream(true)
                        .build();

        try (HarnessAgent agent =
                configuration.knowledgeReasoningAgent(model, properties())) {
            assertThat(agent.getName()).isEqualTo("knowledge-reasoning-agent");
            assertThat(agent.getMaxIters()).isEqualTo(6);
        }
    }
}
