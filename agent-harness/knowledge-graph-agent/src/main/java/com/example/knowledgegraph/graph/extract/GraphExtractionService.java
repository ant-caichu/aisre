package com.example.knowledgegraph.graph.extract;

import com.example.knowledgegraph.corpus.CorpusDocument;
import com.example.knowledgegraph.corpus.CorpusSection;
import com.example.knowledgegraph.graph.model.KnowledgeGraph;
import com.example.knowledgegraph.graph.store.GraphBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 编排文档抽取、规则兜底、图构建与 graph.json 缓存。
 *
 * <p>模式：rule 只用规则；llm 优先 LLM、单篇失败回退规则；auto 在有可用 key 时等价 llm，否则 rule。
 * 缓存键是 corpusHash + mode，任一变化都会重新抽取。
 */
public final class GraphExtractionService {

    private static final Logger log = LoggerFactory.getLogger(GraphExtractionService.class);

    private final GraphExtractor ruleExtractor;
    private final GraphExtractor llmExtractor;
    private final GraphBuilder graphBuilder;
    private final ObjectMapper json;
    private final Path cacheFile;
    private final String extractionMode;
    private final boolean llmAvailable;

    public GraphExtractionService(
            GraphExtractor ruleExtractor,
            GraphExtractor llmExtractor,
            GraphBuilder graphBuilder,
            ObjectMapper json,
            Path cacheFile,
            String extractionMode,
            boolean llmAvailable) {
        this.ruleExtractor = ruleExtractor;
        this.llmExtractor = llmExtractor;
        this.graphBuilder = graphBuilder;
        this.json = json;
        this.cacheFile = cacheFile;
        this.extractionMode = extractionMode;
        this.llmAvailable = llmAvailable;
    }

    /** 当前实际生效的抽取模式：llm 或 rule。 */
    public String effectiveMode() {
        return resolveMode();
    }

    /**
     * 只用规则抽取建图，不访问网络、不读写缓存。
     *
     * <p>用于启动期先提供一份可用的规则图，LLM 抽取随后在后台替换。
     */
    public KnowledgeGraph buildRuleGraph(List<CorpusDocument> documents) {
        if (documents == null || documents.isEmpty()) {
            throw new IllegalArgumentException("documents must not be empty");
        }
        List<ExtractedEntity> entities = new ArrayList<>();
        List<ExtractedRelation> relations = new ArrayList<>();
        for (CorpusDocument document : documents) {
            ExtractionResult result = ruleExtractor.extract(document);
            entities.addAll(result.entities());
            relations.addAll(result.relations());
        }
        return graphBuilder.build(entities, relations);
    }

    public GraphBuildResult load(List<CorpusDocument> documents, boolean forceRebuild) {
        if (documents == null || documents.isEmpty()) {
            throw new IllegalArgumentException("documents must not be empty");
        }
        String mode = resolveMode();
        String corpusHash = corpusHash(documents);

        if (!forceRebuild) {
            GraphBuildResult cached = loadCache(corpusHash, mode);
            if (cached != null) {
                return cached;
            }
        }

        List<ExtractedEntity> entities = new ArrayList<>();
        List<ExtractedRelation> relations = new ArrayList<>();
        Map<String, String> documentModes = new LinkedHashMap<>();

        for (CorpusDocument document : documents) {
            ExtractionResult result;
            String usedMode;
            if ("llm".equals(mode) && llmExtractor != null) {
                try {
                    result = llmExtractor.extract(document);
                    usedMode = "llm";
                } catch (RuntimeException e) {
                    log.warn(
                            "LLM extraction failed for {}, falling back to rule: {}",
                            document.source(),
                            e.toString());
                    result = ruleExtractor.extract(document);
                    usedMode = "rule";
                }
            } else {
                result = ruleExtractor.extract(document);
                usedMode = "rule";
            }
            documentModes.put(document.id(), usedMode);
            entities.addAll(result.entities());
            relations.addAll(result.relations());
        }

        KnowledgeGraph graph = graphBuilder.build(entities, relations);
        writeCache(corpusHash, mode, entities, relations);
        return new GraphBuildResult(graph, mode, documentModes, false);
    }

    private String resolveMode() {
        String requested =
                extractionMode == null
                        ? "auto"
                        : extractionMode.trim().toLowerCase(Locale.ROOT);
        if ("rule".equals(requested)) {
            return "rule";
        }
        boolean canUseLlm = llmAvailable && llmExtractor != null;
        if ("llm".equals(requested) || "auto".equals(requested) || requested.isEmpty()) {
            return canUseLlm ? "llm" : "rule";
        }
        log.warn("unknown extraction mode '{}', falling back to auto", extractionMode);
        return canUseLlm ? "llm" : "rule";
    }

    private GraphBuildResult loadCache(String corpusHash, String mode) {
        if (!Files.isRegularFile(cacheFile)) {
            return null;
        }
        try {
            GraphCache cache = json.readValue(cacheFile.toFile(), GraphCache.class);
            if (cache == null
                    || !corpusHash.equals(cache.corpusHash())
                    || !mode.equals(cache.mode())) {
                return null;
            }
            KnowledgeGraph graph = graphBuilder.build(cache.entities(), cache.relations());
            return new GraphBuildResult(graph, mode, Map.of(), true);
        } catch (Exception e) {
            log.warn("failed to read graph cache {}, rebuilding: {}", cacheFile, e.toString());
            return null;
        }
    }

    private void writeCache(
            String corpusHash,
            String mode,
            List<ExtractedEntity> entities,
            List<ExtractedRelation> relations) {
        try {
            Path parent = cacheFile.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            GraphCache cache =
                    new GraphCache(
                            corpusHash,
                            mode,
                            Instant.now().toString(),
                            entities,
                            relations);
            json.writerWithDefaultPrettyPrinter().writeValue(cacheFile.toFile(), cache);
        } catch (Exception e) {
            log.warn("failed to write graph cache {}: {}", cacheFile, e.toString());
        }
    }

    private static String corpusHash(List<CorpusDocument> documents) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            List<CorpusDocument> sorted =
                    documents.stream()
                            .sorted(Comparator.comparing(CorpusDocument::source))
                            .toList();
            for (CorpusDocument document : sorted) {
                update(digest, document.id());
                update(digest, document.source());
                update(digest, document.title());
                for (CorpusSection section : document.sections()) {
                    update(digest, section.section());
                    update(digest, section.sourceRef());
                    update(digest, section.text());
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception e) {
            throw new IllegalStateException("failed to hash corpus", e);
        }
    }

    private static void update(MessageDigest digest, String value) {
        digest.update((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
    }
}
