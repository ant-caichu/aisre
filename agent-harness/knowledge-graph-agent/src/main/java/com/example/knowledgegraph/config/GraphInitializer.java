package com.example.knowledgegraph.config;

import com.example.knowledgegraph.corpus.CorpusDocument;
import com.example.knowledgegraph.graph.extract.GraphBuildResult;
import com.example.knowledgegraph.graph.extract.GraphExtractionService;
import com.example.knowledgegraph.graph.store.GraphStore;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

/**
 * 启动后加载完整知识图谱。
 *
 * <p>LLM 模式下的抽取可能耗时数分钟，必须放到后台线程：否则 Netty 端口在抽取结束前不会绑定，
 * 浏览器会表现为"启动后页面无法访问"。规则图已在 {@code graphStore} bean 中同步建好，
 * 后台抽取完成后热替换即可。
 */
public final class GraphInitializer implements ApplicationRunner, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(GraphInitializer.class);

    private final GraphExtractionService extractionService;
    private final GraphStore graphStore;
    private final List<CorpusDocument> documents;
    private final ExecutorService executor =
            Executors.newSingleThreadExecutor(
                    runnable -> {
                        Thread thread = new Thread(runnable, "graph-llm-init");
                        thread.setDaemon(true);
                        return thread;
                    });

    public GraphInitializer(
            GraphExtractionService extractionService,
            GraphStore graphStore,
            List<CorpusDocument> documents) {
        this.extractionService = extractionService;
        this.graphStore = graphStore;
        this.documents = List.copyOf(documents);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!"llm".equals(extractionService.effectiveMode())) {
            // 规则模式是本地计算，同步加载即可，同时写入 graph.json 缓存
            GraphBuildResult result = extractionService.load(documents, false);
            graphStore.replace(result.graph());
            log.info(
                    "knowledge graph ready: mode={} entities={} relations={}",
                    result.mode(),
                    result.graph().entityCount(),
                    result.graph().relationCount());
            return;
        }

        log.info("LLM 抽取在后台执行，规则图立即可用");
        executor.submit(
                () -> {
                    try {
                        GraphBuildResult result = extractionService.load(documents, false);
                        graphStore.replace(result.graph());
                        log.info(
                                "LLM graph ready: entities={} relations={} fromCache={}",
                                result.graph().entityCount(),
                                result.graph().relationCount(),
                                result.fromCache());
                    } catch (RuntimeException e) {
                        log.warn(
                                "LLM graph build failed, keeping rule graph: {}", e.toString());
                    }
                });
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
