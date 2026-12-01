package com.example.knowledgegraph.corpus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把带 front matter 的 Markdown 文档切成 {@link CorpusDocument}。
 *
 * <p>格式：
 * <pre>
 * ---
 * id: price-guard
 * title: 保价与声明价值赔付规则
 * ---
 * ## 适用场景
 * 正文……
 * </pre>
 *
 * <p>每个 {@code ##} 小节保留整段文本（不切 chunk），因为关系抽取需要句子上下文。
 */
public final class MarkdownCorpusLoader {

    private static final Pattern SECTION_HEADING = Pattern.compile("(?m)^##\\s+(.+?)\\s*$");

    public CorpusDocument parse(String source, String markdown) {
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

        StringBuilder body = new StringBuilder();
        for (int i = close + 1; i < lines.length; i++) {
            if (body.length() > 0) {
                body.append('\n');
            }
            body.append(lines[i]);
        }
        String bodyText = body.toString().trim();
        if (bodyText.isEmpty()) {
            throw new IllegalArgumentException("empty knowledge document: " + source);
        }

        List<CorpusSection> sections = splitSections(source, bodyText);
        if (sections.isEmpty()) {
            throw new IllegalArgumentException("empty knowledge document: " + source);
        }
        return new CorpusDocument(id, source, title, sections);
    }

    public List<CorpusDocument> parseAll(Map<String, String> sources) {
        if (sources == null || sources.isEmpty()) {
            throw new IllegalArgumentException("no corpus sources configured");
        }
        List<CorpusDocument> documents = new ArrayList<>(sources.size());
        Map<String, String> idToSource = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : sources.entrySet()) {
            CorpusDocument document = parse(entry.getKey(), entry.getValue());
            String previous = idToSource.putIfAbsent(document.id(), entry.getKey());
            if (previous != null) {
                throw new IllegalArgumentException(
                        "duplicate document id '" + document.id() + "' in "
                                + previous + " and " + entry.getKey());
            }
            documents.add(document);
        }
        return List.copyOf(documents);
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
            meta.put(line.substring(0, colon).trim(), line.substring(colon + 1).trim());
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

    private static List<CorpusSection> splitSections(String source, String body) {
        Matcher matcher = SECTION_HEADING.matcher(body);
        List<CorpusSection> sections = new ArrayList<>();
        if (!matcher.find()) {
            sections.add(new CorpusSection("正文", source + "#正文", body));
            return sections;
        }

        String preamble = body.substring(0, matcher.start()).trim();
        if (!preamble.isEmpty()) {
            sections.add(new CorpusSection("正文", source + "#正文", preamble));
        }

        String section = matcher.group(1).trim();
        int contentStart = matcher.end();
        while (matcher.find()) {
            addSection(sections, source, section, body.substring(contentStart, matcher.start()));
            section = matcher.group(1).trim();
            contentStart = matcher.end();
        }
        addSection(sections, source, section, body.substring(contentStart));
        return sections;
    }

    private static void addSection(
            List<CorpusSection> sections, String source, String section, String text) {
        String trimmed = text.trim();
        if (!trimmed.isEmpty()) {
            sections.add(new CorpusSection(section, source + "#" + section, trimmed));
        }
    }
}
