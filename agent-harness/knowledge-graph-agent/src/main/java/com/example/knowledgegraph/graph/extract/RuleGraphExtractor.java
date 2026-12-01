package com.example.knowledgegraph.graph.extract;

import com.example.knowledgegraph.corpus.CorpusDocument;
import com.example.knowledgegraph.corpus.CorpusSection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 基于实体词典 + 关系事实/句式规则的离线抽取器。
 *
 * <p>先解析 {@code ## 关系事实} 里的 {@code - 主语 | 关系 | 宾语 | 证据} 行，
 * 再对普通句子按谓词关键词取前后最近的实体提及。只保留两端都能命中的关系。
 */
public final class RuleGraphExtractor implements GraphExtractor {

    private static final Pattern FACT_LINE =
            Pattern.compile("(?m)^-\\s*(.+?)\\s*\\|\\s*(.+?)\\s*\\|\\s*(.+?)\\s*\\|\\s*(.+?)\\s*$");

    private static final List<String> PREDICATES =
            List.of("适用于", "不支持", "需要", "包括", "触发", "导致", "赔付", "补偿", "判定", "关联", "依据");

    private final EntityDictionary dictionary;

    public RuleGraphExtractor(EntityDictionary dictionary) {
        this.dictionary = Objects.requireNonNull(dictionary, "dictionary");
    }

    @Override
    public ExtractionResult extract(CorpusDocument document) {
        Map<String, ExtractedEntity> entities = new LinkedHashMap<>();
        Map<String, ExtractedRelation> relations = new LinkedHashMap<>();

        for (CorpusSection section : document.sections()) {
            Matcher factMatcher = FACT_LINE.matcher(section.text());
            while (factMatcher.find()) {
                addFact(
                        factMatcher.group(1),
                        factMatcher.group(2),
                        factMatcher.group(3),
                        factMatcher.group(4),
                        section.sourceRef(),
                        entities,
                        relations);
            }

            for (String line : section.text().split("\n")) {
                if (line.trim().startsWith("-")) {
                    continue;
                }
                for (String sentence : line.split("[。；;]")) {
                    String trimmed = sentence.trim();
                    if (!trimmed.isEmpty()) {
                        addSentence(trimmed, section.sourceRef(), entities, relations);
                    }
                }
            }
        }

        return new ExtractionResult(
                List.copyOf(entities.values()), List.copyOf(relations.values()));
    }

    private void addFact(
            String subjectText,
            String relation,
            String objectText,
            String evidence,
            String sourceRef,
            Map<String, ExtractedEntity> entities,
            Map<String, ExtractedRelation> relations) {
        var subject = dictionary.find(subjectText);
        var object = dictionary.find(objectText);
        if (subject.isEmpty() || object.isEmpty()) {
            return;
        }
        addRelation(
                subject.get(),
                relation.trim(),
                object.get(),
                evidence.trim(),
                sourceRef,
                entities,
                relations);
    }

    private void addSentence(
            String sentence,
            String sourceRef,
            Map<String, ExtractedEntity> entities,
            Map<String, ExtractedRelation> relations) {
        List<EntityDictionary.Mention> mentions = dictionary.findMentionSpans(sentence);
        String predicate = null;
        int predicateStart = -1;
        for (String candidate : PREDICATES) {
            int index = indexOutsideMentions(sentence, candidate, mentions);
            if (index < 0) {
                continue;
            }
            if (predicateStart < 0
                    || index < predicateStart
                    || (index == predicateStart && candidate.length() > predicate.length())) {
                predicate = candidate;
                predicateStart = index;
            }
        }
        if (predicate == null) {
            return;
        }

        EntityDictionary.Mention subject = null;
        EntityDictionary.Mention object = null;
        int predicateEnd = predicateStart + predicate.length();
        for (EntityDictionary.Mention mention : mentions) {
            if (mention.end() <= predicateStart) {
                subject = mention;
            } else if (mention.start() >= predicateEnd && object == null) {
                object = mention;
            }
        }
        if (subject == null || object == null) {
            return;
        }
        if (subject.entry().name().equals(object.entry().name())) {
            return;
        }
        addRelation(
                subject.entry(),
                predicate,
                object.entry(),
                sentence,
                sourceRef,
                entities,
                relations);
    }

    private static int indexOutsideMentions(
            String sentence, String predicate, List<EntityDictionary.Mention> mentions) {
        int index = sentence.indexOf(predicate);
        while (index >= 0) {
            boolean inside = false;
            for (EntityDictionary.Mention mention : mentions) {
                if (index >= mention.start() && index < mention.end()) {
                    inside = true;
                    break;
                }
            }
            if (!inside) {
                return index;
            }
            index = sentence.indexOf(predicate, index + 1);
        }
        return -1;
    }

    private static void addRelation(
            EntityDictionary.Entry subject,
            String predicate,
            EntityDictionary.Entry object,
            String evidence,
            String sourceRef,
            Map<String, ExtractedEntity> entities,
            Map<String, ExtractedRelation> relations) {
        if (predicate == null || predicate.isBlank()) {
            return;
        }
        entities.putIfAbsent(
                subject.name(),
                new ExtractedEntity(subject.name(), subject.type(), subject.aliases()));
        entities.putIfAbsent(
                object.name(),
                new ExtractedEntity(object.name(), object.type(), object.aliases()));
        String key = subject.name() + '\u0000' + predicate + '\u0000' + object.name();
        relations.putIfAbsent(
                key,
                new ExtractedRelation(
                        subject.name(), predicate, object.name(), evidence, sourceRef));
    }
}
