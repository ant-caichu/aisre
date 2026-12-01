package com.example.knowledgegraph.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.knowledgegraph.corpus.CorpusDocument;
import com.example.knowledgegraph.corpus.CorpusSection;
import com.example.knowledgegraph.graph.extract.ExtractedEntity;
import com.example.knowledgegraph.graph.extract.ExtractedRelation;
import com.example.knowledgegraph.graph.extract.ExtractionResult;
import com.example.knowledgegraph.graph.extract.GraphExtractionService;
import com.example.knowledgegraph.graph.extract.GraphExtractor;
import com.example.knowledgegraph.graph.model.Entity;
import com.example.knowledgegraph.graph.store.GraphBuilder;
import com.example.knowledgegraph.graph.store.GraphStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GraphInitializerTest {

    @TempDir Path temp;

    private final GraphBuilder builder = new GraphBuilder();
    private final ObjectMapper json = new ObjectMapper();
    private final CorpusDocument document =
            new CorpusDocument(
                    "d1",
                    "knowledge/d1.md",
                    "d1",
                    List.of(
                            new CorpusSection(
                                    "s", "knowledge/d1.md#s", "保价服务包含声明价值")));

    private static ExtractionResult result(String name) {
        return new ExtractionResult(
                List.of(
                        new ExtractedEntity(name, "服务", List.of()),
                        new ExtractedEntity(name + "-对象", "对象", List.of())),
                List.of(
                        new ExtractedRelation(
                                name,
                                "包含",
                                name + "-对象",
                                "evidence",
                                "knowledge/d1.md#s")));
    }

    private GraphExtractionService service(
            String mode, GraphExtractor rule, GraphExtractor llm, boolean llmAvailable) {
        return new GraphExtractionService(
                rule,
                llm,
                builder,
                json,
                temp.resolve("graph.json"),
                mode,
                llmAvailable);
    }

    @Test
    void llmModeReturnsImmediatelyAndReplacesGraphInBackground() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger llmCalls = new AtomicInteger();
        GraphExtractor llm =
                doc -> {
                    llmCalls.incrementAndGet();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return result("LLM");
                };
        GraphExtractionService service =
                service("llm", doc -> result("RULE"), llm, true);
        GraphStore store = new GraphStore(service.buildRuleGraph(List.of(document)));

        GraphInitializer initializer = new GraphInitializer(service, store, List.of(document));
        try {
            initializer.run(null);

            // run() 已返回，说明没有同步等待 LLM；当前仍是规则图
            assertThat(entityNames(store)).containsExactlyInAnyOrder("RULE", "RULE-对象");

            release.countDown();
            awaitEntity(store, "LLM", 5);
            assertThat(entityNames(store)).containsExactlyInAnyOrder("LLM", "LLM-对象");
            assertThat(llmCalls.get()).isEqualTo(1);
        } finally {
            initializer.close();
        }
    }

    @Test
    void ruleModeBuildsSynchronouslyAndWritesCache() {
        AtomicInteger llmCalls = new AtomicInteger();
        GraphExtractor llm =
                doc -> {
                    llmCalls.incrementAndGet();
                    return result("LLM");
                };
        GraphExtractionService service =
                service("rule", doc -> result("RULE"), llm, true);
        GraphStore store = new GraphStore(service.buildRuleGraph(List.of(document)));

        GraphInitializer initializer = new GraphInitializer(service, store, List.of(document));
        try {
            initializer.run(null);

            assertThat(llmCalls.get()).isZero();
            assertThat(entityNames(store)).containsExactlyInAnyOrder("RULE", "RULE-对象");
            assertThat(Files.exists(temp.resolve("graph.json"))).isTrue();
        } finally {
            initializer.close();
        }
    }

    private static List<String> entityNames(GraphStore store) {
        return store.current().entities().values().stream().map(Entity::name).toList();
    }

    private static void awaitEntity(GraphStore store, String name, int timeoutSeconds)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (System.nanoTime() < deadline) {
            if (entityNames(store).contains(name)) {
                return;
            }
            Thread.sleep(20);
        }
    }
}
