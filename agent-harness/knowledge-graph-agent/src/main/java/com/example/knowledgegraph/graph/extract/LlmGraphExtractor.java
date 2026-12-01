package com.example.knowledgegraph.graph.extract;

import com.example.knowledgegraph.corpus.CorpusDocument;
import com.example.knowledgegraph.corpus.CorpusSection;
import com.example.knowledgegraph.graph.model.NameNormalizer;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.UserMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/** 用 LLM 从单篇文档抽取实体/关系；每篇一次调用。 */
public final class LlmGraphExtractor implements GraphExtractor {

    private final ReActAgent agent;
    private final ObjectMapper json;
    private final int timeoutSeconds;

    public LlmGraphExtractor(ReActAgent agent, ObjectMapper json, int timeoutSeconds) {
        this.agent = agent;
        this.json = json;
        this.timeoutSeconds = timeoutSeconds;
    }

    @Override
    public ExtractionResult extract(CorpusDocument document) {
        Msg reply;
        try {
            reply =
                    agent.call(
                                    List.of(new UserMessage(buildPrompt(document))),
                                    RuntimeContext.builder()
                                            .sessionId("extract:" + document.id())
                                            .build())
                            .block(Duration.ofSeconds(timeoutSeconds));
        } catch (RuntimeException e) {
            throw new ExtractionException(
                    "LLM extraction failed for " + document.id(), e);
        }
        if (reply == null || reply.getTextContent() == null || reply.getTextContent().isBlank()) {
            throw new ExtractionException("LLM returned empty extraction for " + document.id());
        }

        ExtractionResult raw;
        try {
            raw = json.readValue(extractJson(reply.getTextContent()), ExtractionResult.class);
        } catch (Exception e) {
            throw new ExtractionException(
                    "invalid extraction JSON for " + document.id(), e);
        }
        return validate(document, raw);
    }

    private static String buildPrompt(CorpusDocument document) {
        StringJoiner sources = new StringJoiner("\n");
        StringBuilder body = new StringBuilder();
        for (CorpusSection section : document.sections()) {
            sources.add("- " + section.sourceRef());
            body.append("[来源: ")
                    .append(section.sourceRef())
                    .append("]\n")
                    .append(section.text())
                    .append("\n\n");
        }
        return """
                请从下面的文档抽取实体和关系，只输出 JSON，不要解释。
                JSON 结构：
                {"entities":[{"name":"实体名","type":"服务|规则|事件|凭证|属性|对象|动作|其他","aliases":["别名"]}],
                 "relations":[{"source":"实体名","relation":"关系","target":"实体名",
                               "evidence":"原文证据句","sourceRef":"来源"}]}
                可用来源：
                %s

                文档标题：%s
                文档正文：
                %s
                """
                .formatted(sources, document.title(), body);
    }

    private static String extractJson(String text) {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new ExtractionException("no JSON object found in LLM reply");
        }
        return text.substring(start, end + 1);
    }

    private static ExtractionResult validate(CorpusDocument document, ExtractionResult raw) {
        Set<String> validSources = new LinkedHashSet<>();
        for (CorpusSection section : document.sections()) {
            validSources.add(section.sourceRef());
        }

        Map<String, ExtractedEntity> entities = new LinkedHashMap<>();
        Map<String, String> aliasIndex = new LinkedHashMap<>();
        for (ExtractedEntity entity : raw.entities()) {
            if (entity == null || entity.name() == null || entity.name().isBlank()) {
                continue;
            }
            String name = entity.name().trim();
            String key = NameNormalizer.normalize(name);
            if (key.isEmpty() || entities.containsKey(key)) {
                continue;
            }
            String type =
                    entity.type() == null || entity.type().isBlank()
                            ? "未分类"
                            : entity.type().trim();
            List<String> aliases = new ArrayList<>();
            for (String alias : entity.aliases()) {
                if (alias != null && !alias.isBlank()) {
                    aliases.add(alias.trim());
                }
            }
            ExtractedEntity cleaned = new ExtractedEntity(name, type, aliases);
            entities.put(key, cleaned);
            aliasIndex.putIfAbsent(key, key);
            for (String alias : aliases) {
                aliasIndex.putIfAbsent(NameNormalizer.normalize(alias), key);
            }
        }

        Map<String, ExtractedRelation> relations = new LinkedHashMap<>();
        for (ExtractedRelation relation : raw.relations()) {
            if (relation == null) {
                continue;
            }
            String subjectKey = resolve(relation.source(), aliasIndex);
            String objectKey = resolve(relation.target(), aliasIndex);
            if (subjectKey == null
                    || objectKey == null
                    || relation.relation() == null
                    || relation.relation().isBlank()) {
                continue;
            }
            if (relation.sourceRef() == null
                    || !validSources.contains(relation.sourceRef())) {
                continue;
            }
            String subjectName = entities.get(subjectKey).name();
            String objectName = entities.get(objectKey).name();
            String predicate = relation.relation().trim();
            String key = subjectName + '\u0000' + predicate + '\u0000' + objectName;
            relations.putIfAbsent(
                    key,
                    new ExtractedRelation(
                            subjectName,
                            predicate,
                            objectName,
                            relation.evidence() == null ? "" : relation.evidence().trim(),
                            relation.sourceRef()));
        }
        return new ExtractionResult(
                List.copyOf(entities.values()), List.copyOf(relations.values()));
    }

    private static String resolve(String name, Map<String, String> aliasIndex) {
        String key = NameNormalizer.normalize(name);
        return key.isEmpty() ? null : aliasIndex.get(key);
    }
}
