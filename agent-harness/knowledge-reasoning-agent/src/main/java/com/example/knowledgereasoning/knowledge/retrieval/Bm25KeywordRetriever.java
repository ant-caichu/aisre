package com.example.knowledgereasoning.knowledge.retrieval;

import com.example.knowledgereasoning.knowledge.model.KnowledgeChunk;
import com.example.knowledgereasoning.knowledge.model.RetrievalHit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 基于 BM25 的中文关键词检索器，用于计算查询语句与文档之间的相关性评分
 *
 * <p>索引文本 = 标题×2 + 小节名×2 + keywords×2 + 正文，给元数据更高权重。
 * 分数相同按 chunkId 升序，保证相同输入得到相同输出。
 */
public final class Bm25KeywordRetriever implements Retriever {

    private static final double K1 = 1.2;
    private static final double B = 0.75;
    private static final int MAX_MATCHED_TERMS = 8;

    private final List<KnowledgeChunk> chunks;
    private final double minScore;
    private final List<Map<String, Integer>> termFrequencies;
    private final int[] lengths;
    private final Map<String, Integer> documentFrequencies;
    private final double averageLength;

    public Bm25KeywordRetriever(List<KnowledgeChunk> chunks) {
        this(chunks, 0.0);
    }

    public Bm25KeywordRetriever(List<KnowledgeChunk> chunks, double minScore) {
        if (chunks == null) {
            throw new IllegalArgumentException("chunks must not be null");
        }
        this.chunks = List.copyOf(chunks);
        this.minScore = minScore;

        List<Map<String, Integer>> frequencies = new ArrayList<>(this.chunks.size());
        int[] docLengths = new int[this.chunks.size()];
        Map<String, Integer> df = new HashMap<>();
        long totalLength = 0;

        for (int i = 0; i < this.chunks.size(); i++) {
            KnowledgeChunk chunk = this.chunks.get(i);
            List<String> tokens = ChineseTextTokenizer.tokenize(indexText(chunk));
            Map<String, Integer> tf = new HashMap<>();
            for (String token : tokens) {
                tf.merge(token, 1, Integer::sum);
            }
            frequencies.add(Map.copyOf(tf));
            docLengths[i] = tokens.size();
            totalLength += tokens.size();
            for (String term : tf.keySet()) {
                df.merge(term, 1, Integer::sum);
            }
        }

        this.termFrequencies = List.copyOf(frequencies);
        this.lengths = docLengths;
        this.documentFrequencies = Map.copyOf(df);
        this.averageLength =
                this.chunks.isEmpty() ? 0.0 : (double) totalLength / this.chunks.size();
    }

    @Override
    public List<RetrievalHit> retrieve(String query, int topK) {
        if (query == null || query.isBlank() || topK <= 0 || chunks.isEmpty()) {
            return List.of();
        }
        List<String> queryTerms =
                List.copyOf(new LinkedHashSet<>(ChineseTextTokenizer.tokenize(query)));
        if (queryTerms.isEmpty()) {
            return List.of();
        }

        List<RetrievalHit> hits = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            Map<String, Integer> tf = termFrequencies.get(i);
            double score = 0.0;
            List<String> matched = new ArrayList<>();
            for (String term : queryTerms) {
                Integer documentFrequency = documentFrequencies.get(term);
                Integer termFrequency = tf.get(term);
                if (documentFrequency == null || termFrequency == null) {
                    continue;
                }
                double idf = idf(documentFrequency);
                double denominator =
                        termFrequency
                                + K1
                                        * (1 - B
                                                + B * lengths[i]
                                                        / Math.max(averageLength, 1e-9));
                score += idf * (termFrequency * (K1 + 1)) / denominator;
                matched.add(term);
            }
            if (score > 0 && score >= minScore) {
                matched.sort(
                        Comparator.comparingDouble(this::idfOf)
                                .reversed()
                                .thenComparing(Comparator.naturalOrder()));
                if (matched.size() > MAX_MATCHED_TERMS) {
                    matched = new ArrayList<>(matched.subList(0, MAX_MATCHED_TERMS));
                }
                hits.add(new RetrievalHit(chunks.get(i), score, matched));
            }
        }

        hits.sort(
                Comparator.comparingDouble(RetrievalHit::score)
                        .reversed()
                        .thenComparing(hit -> hit.chunk().chunkId()));
        return List.copyOf(hits.subList(0, Math.min(topK, hits.size())));
    }

    private static String indexText(KnowledgeChunk chunk) {
        StringBuilder text = new StringBuilder();
        for (int repeat = 0; repeat < 2; repeat++) {
            text.append(chunk.title()).append(' ');
        }
        for (int repeat = 0; repeat < 2; repeat++) {
            text.append(chunk.section()).append(' ');
        }
        for (int repeat = 0; repeat < 2; repeat++) {
            text.append(String.join(" ", chunk.keywords())).append(' ');
        }
        text.append(chunk.content());
        return text.toString();
    }

    private double idfOf(String term) {
        Integer df = documentFrequencies.get(term);
        return df == null ? 0.0 : idf(df);
    }

    private double idf(int documentFrequency) {
        return Math.log(
                1.0
                        + (chunks.size() - documentFrequency + 0.5)
                                / (documentFrequency + 0.5));
    }
}
