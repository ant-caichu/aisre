package com.example.knowledgereasoning.web.dto;

import com.example.knowledgereasoning.knowledge.model.KnowledgeChunk;
import com.example.knowledgereasoning.knowledge.model.RetrievalHit;
import com.example.knowledgereasoning.reasoning.RetrievalResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 领域对象 → 展示 DTO。 */
public final class Views {

    private static final int PREVIEW_CHARS = 160;

    private Views() {}

    public static RetrievalView retrieval(RetrievalResult result) {
        List<HitView> hits = new ArrayList<>(result.hits().size());
        for (int i = 0; i < result.hits().size(); i++) {
            RetrievalHit hit = result.hits().get(i);
            KnowledgeChunk chunk = hit.chunk();
            hits.add(
                    new HitView(
                            i + 1,
                            chunk.chunkId(),
                            chunk.docId(),
                            chunk.title(),
                            chunk.section(),
                            chunk.source(),
                            hit.score(),
                            hit.matchedTerms(),
                            preview(chunk.content())));
        }
        return new RetrievalView(result.query(), result.topK(), hits);
    }

    public static KnowledgeView knowledge(List<KnowledgeChunk> chunks) {
        Map<String, List<KnowledgeChunk>> byDocument = new LinkedHashMap<>();
        for (KnowledgeChunk chunk : chunks) {
            byDocument.computeIfAbsent(chunk.docId(), key -> new ArrayList<>()).add(chunk);
        }

        List<DocumentView> documents = new ArrayList<>(byDocument.size());
        for (List<KnowledgeChunk> documentChunks : byDocument.values()) {
            KnowledgeChunk first = documentChunks.get(0);
            List<SectionView> sections =
                    documentChunks.stream()
                            .map(
                                    chunk ->
                                            new SectionView(
                                                    chunk.chunkId(),
                                                    chunk.section(),
                                                    chunk.source(),
                                                    preview(chunk.content())))
                            .toList();
            documents.add(
                    new DocumentView(
                            first.docId(), first.title(), first.keywords(), sections));
        }
        return new KnowledgeView(documents, chunks.size());
    }

    private static String preview(String content) {
        String normalized = content.replaceAll("\\s+", " ").trim();
        return normalized.length() <= PREVIEW_CHARS
                ? normalized
                : normalized.substring(0, PREVIEW_CHARS) + "…";
    }
}
