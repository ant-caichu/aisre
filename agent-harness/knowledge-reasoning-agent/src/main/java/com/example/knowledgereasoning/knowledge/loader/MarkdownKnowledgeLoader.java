package com.example.knowledgereasoning.knowledge.loader;

import com.example.knowledgereasoning.knowledge.model.KnowledgeChunk;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把带 front matter 的 Markdown 知识文档切成 {@link KnowledgeChunk}。
 *
 * <p>格式约定：
 * <pre>
 * ---
 * id: price-guard
 * title: 保价与声明价值赔付规则
 * keywords: 保价, 赔付, 丢件
 * ---
 * ## 适用场景
 * 正文……
 * </pre>
 *
 * <p>每个 {@code ##} 小节切一个 chunk；无小节时整篇作为“正文”。纯 Java、无 Spring 依赖，
 * 便于被其它模块复用。
 */
public final class MarkdownKnowledgeLoader {

    private static final Pattern SECTION_HEADING = Pattern.compile("(?m)^##\\s+(.+?)\\s*$");

    /** 按输入顺序解析多篇文档；重复 docId 直接失败。 */
    public List<KnowledgeChunk> parseAll(Map<String, String> sources) {
        if (sources == null || sources.isEmpty()) {
            throw new IllegalArgumentException("no knowledge sources configured");
        }
        List<KnowledgeChunk> all = new ArrayList<>();
        Map<String, String> docIdToSource = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : sources.entrySet()) {
            List<KnowledgeChunk> chunks = parse(entry.getKey(), entry.getValue());
            String docId = chunks.get(0).docId();
            String previous = docIdToSource.putIfAbsent(docId, entry.getKey());
            if (previous != null) {
                throw new IllegalArgumentException(
                        "duplicate document id '" + docId + "' in "
                                + previous + " and " + entry.getKey());
            }
            all.addAll(chunks);
        }
        return List.copyOf(all);
    }

    /** 解析单篇文档；{@code source} 形如 {@code knowledge/price-guard.md}。 */
    public List<KnowledgeChunk> parse(String source, String markdown) {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("source must not be blank");
        }
        if (markdown == null || markdown.isBlank()) {
            throw new IllegalArgumentException("markdown must not be blank: " + source);
        }

        String normalized = markdown.replace("\r\n", "\n").replace('\r', '\n');
        if (normalized.startsWith("﻿")) {
            normalized = normalized.substring(1);
        }
        String[] lines = normalized.split("\n", -1);
        if (lines.length == 0 || !"---".equals(lines[0].trim())) {
            throw new IllegalArgumentException("missing front matter in " + source);
        }

        int close = -1;
        for (int i = 1; i < lines.length; i++) {
            if ("---".equals(lines[i].trim())) {
                close = i;
                break;
            }
        }
        if (close < 0) {
            throw new IllegalArgumentException("unclosed front matter in " + source);
        }

        Map<String, String> meta = parseFrontMatter(lines, close, source);
        String id = require(meta, "id", source);
        String title = require(meta, "title", source);
        List<String> keywords = parseKeywords(meta.get("keywords"));

        StringBuilder bodyBuilder = new StringBuilder();
        for (int i = close + 1; i < lines.length; i++) {
            if (bodyBuilder.length() > 0) {
                bodyBuilder.append('\n');
            }
            bodyBuilder.append(lines[i]);
        }
        String body = bodyBuilder.toString().trim();
        if (body.isEmpty()) {
            throw new IllegalArgumentException("empty knowledge document: " + source);
        }

        List<KnowledgeChunk> chunks = splitSections(source, id, title, keywords, body);
        if (chunks.isEmpty()) {
            throw new IllegalArgumentException("empty knowledge document: " + source);
        }
        return List.copyOf(chunks);
    }

    private static Map<String, String> parseFrontMatter(
            String[] lines, int close, String source) {
        Map<String, String> meta = new LinkedHashMap<>();
        for (int i = 1; i < close; i++) {
            String line = lines[i];
            if (line.isBlank()) {
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                throw new IllegalArgumentException(
                        "invalid front matter line in " + source + ": " + line);
            }
            String key = line.substring(0, colon).trim();
            String value = line.substring(colon + 1).trim();
            meta.put(key, value);
        }
        return meta;
    }

    private static String require(Map<String, String> meta, String key, String source) {
        String value = meta.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    "missing required front matter key '" + key + "' in " + source);
        }
        return value.trim();
    }

    private static List<String> parseKeywords(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        Set<String> keywords = new LinkedHashSet<>();
        for (String token : raw.split("[,，]")) {
            String keyword = token.trim();
            if (!keyword.isEmpty()) {
                keywords.add(keyword);
            }
        }
        return List.copyOf(keywords);
    }

    private static List<KnowledgeChunk> splitSections(
            String source,
            String docId,
            String title,
            List<String> keywords,
            String body) {
        Matcher matcher = SECTION_HEADING.matcher(body);
        List<KnowledgeChunk> chunks = new ArrayList<>();
        int index = 0;

        int firstHeading = matcher.find() ? matcher.start() : -1;
        if (firstHeading < 0) {
            return List.of(chunk(source, docId, title, "正文", keywords, body, 1));
        }

        String preamble = body.substring(0, firstHeading).trim();
        if (!preamble.isEmpty()) {
            index++;
            chunks.add(chunk(source, docId, title, "正文", keywords, preamble, index));
        }

        String section = matcher.group(1).trim();
        int contentStart = matcher.end();
        while (matcher.find()) {
            String content = body.substring(contentStart, matcher.start()).trim();
            if (!content.isEmpty()) {
                index++;
                chunks.add(chunk(source, docId, title, section, keywords, content, index));
            }
            section = matcher.group(1).trim();
            contentStart = matcher.end();
        }

        String tail = body.substring(contentStart).trim();
        if (!tail.isEmpty()) {
            index++;
            chunks.add(chunk(source, docId, title, section, keywords, tail, index));
        }
        return chunks;
    }

    private static KnowledgeChunk chunk(
            String source,
            String docId,
            String title,
            String section,
            List<String> keywords,
            String content,
            int index) {
        return new KnowledgeChunk(
                docId + "#" + index,
                docId,
                title,
                section,
                source + "#" + section,
                keywords,
                content);
    }
}
