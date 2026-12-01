package com.example.knowledgegraph.graph.store;

import com.example.knowledgegraph.graph.extract.ExtractedEntity;
import com.example.knowledgegraph.graph.extract.ExtractedRelation;
import com.example.knowledgegraph.graph.model.Entity;
import com.example.knowledgegraph.graph.model.KnowledgeGraph;
import com.example.knowledgegraph.graph.model.NameNormalizer;
import com.example.knowledgegraph.graph.model.Relation;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 把抽取结果去重、校验端点并构建邻接表。
 *
 * <p>实体 id 使用首次出现的展示名；关系端点可按名称或别名解析；悬空关系丢弃。
 * 同一三元组合并 evidence/sourceRef，关系 id 按排序后稳定生成 rel-1、rel-2……
 */
public final class GraphBuilder {

    public KnowledgeGraph build(
            List<ExtractedEntity> entities, List<ExtractedRelation> relations) {
        Map<String, EntityAccumulator> accumulators = new LinkedHashMap<>();
        for (ExtractedEntity entity : safe(entities)) {
            if (entity == null || isBlank(entity.name())) {
                continue;
            }
            String key = NameNormalizer.normalize(entity.name());
            if (key.isEmpty()) {
                continue;
            }
            accumulators
                    .computeIfAbsent(key, ignored -> new EntityAccumulator(entity.name().trim()))
                    .merge(entity);
        }

        Map<String, String> aliasIndex = new LinkedHashMap<>();
        for (Map.Entry<String, EntityAccumulator> entry : accumulators.entrySet()) {
            aliasIndex.putIfAbsent(entry.getKey(), entry.getKey());
            for (String alias : entry.getValue().aliases) {
                String aliasKey = NameNormalizer.normalize(alias);
                if (!aliasKey.isEmpty()) {
                    aliasIndex.putIfAbsent(aliasKey, entry.getKey());
                }
            }
        }

        Map<String, RelationAccumulator> relationMap = new LinkedHashMap<>();
        for (ExtractedRelation relation : safe(relations)) {
            if (relation == null) {
                continue;
            }
            String subjectKey = resolve(relation.source(), accumulators, aliasIndex);
            String objectKey = resolve(relation.target(), accumulators, aliasIndex);
            String predicate = relation.relation() == null ? "" : relation.relation().trim();
            if (subjectKey == null || objectKey == null || predicate.isEmpty()) {
                continue;
            }
            String tripleKey = subjectKey + '\u0000' + predicate + '\u0000' + objectKey;
            relationMap
                    .computeIfAbsent(
                            tripleKey,
                            ignored ->
                                    new RelationAccumulator(subjectKey, predicate, objectKey))
                    .merge(relation);
            accumulators.get(subjectKey).addSourceRef(relation.sourceRef());
            accumulators.get(objectKey).addSourceRef(relation.sourceRef());
        }

        Map<String, Entity> entitiesById = new LinkedHashMap<>();
        Map<String, String> keyToId = new LinkedHashMap<>();
        for (Map.Entry<String, EntityAccumulator> entry : accumulators.entrySet()) {
            Entity entity = entry.getValue().toEntity();
            entitiesById.put(entity.id(), entity);
            keyToId.put(entry.getKey(), entity.id());
        }

        List<RelationAccumulator> sorted = new ArrayList<>(relationMap.values());
        sorted.sort(
                Comparator.comparing(
                                (RelationAccumulator relation) -> keyToId.get(relation.subjectKey))
                        .thenComparing(relation -> relation.predicate)
                        .thenComparing(relation -> keyToId.get(relation.objectKey)));

        List<Relation> relationsById = new ArrayList<>(sorted.size());
        Map<String, List<Relation>> outgoing = new LinkedHashMap<>();
        Map<String, List<Relation>> incoming = new LinkedHashMap<>();
        int index = 0;
        for (RelationAccumulator accumulator : sorted) {
            String subjectId = keyToId.get(accumulator.subjectKey);
            String objectId = keyToId.get(accumulator.objectKey);
            Relation relation =
                    new Relation(
                            "rel-" + (++index),
                            subjectId,
                            accumulator.predicate,
                            objectId,
                            accumulator.evidence,
                            accumulator.sourceRef,
                            1.0);
            relationsById.add(relation);
            outgoing.computeIfAbsent(subjectId, ignored -> new ArrayList<>()).add(relation);
            incoming.computeIfAbsent(objectId, ignored -> new ArrayList<>()).add(relation);
        }

        return new KnowledgeGraph(entitiesById, outgoing, incoming, relationsById);
    }

    private static String resolve(
            String name,
            Map<String, EntityAccumulator> entities,
            Map<String, String> aliasIndex) {
        String key = NameNormalizer.normalize(name);
        if (key.isEmpty()) {
            return null;
        }
        if (entities.containsKey(key)) {
            return key;
        }
        return aliasIndex.get(key);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static <T> List<T> safe(List<T> values) {
        return values == null ? List.of() : values;
    }

    private static String mergeText(String current, String incoming) {
        if (isBlank(incoming)) {
            return current;
        }
        if (isBlank(current)) {
            return incoming.trim();
        }
        String next = incoming.trim();
        if (current.contains(next)) {
            return current;
        }
        if (next.contains(current)) {
            return next;
        }
        return current + "；" + next;
    }

    private static final class EntityAccumulator {
        private final String name;
        private String type;
        private final Set<String> aliases = new LinkedHashSet<>();
        private final Set<String> sourceRefs = new LinkedHashSet<>();

        private EntityAccumulator(String name) {
            this.name = name;
        }

        private void merge(ExtractedEntity entity) {
            if (isBlank(type) && !isBlank(entity.type())) {
                type = entity.type().trim();
            }
            if (!entity.name().trim().equals(name)) {
                addAlias(entity.name());
            }
            for (String alias : entity.aliases()) {
                addAlias(alias);
            }
        }

        private void addAlias(String alias) {
            if (isBlank(alias)) {
                return;
            }
            String trimmed = alias.trim();
            if (!trimmed.equals(name) && !NameNormalizer.normalize(trimmed).isEmpty()) {
                aliases.add(trimmed);
            }
        }

        private void addSourceRef(String sourceRef) {
            if (!isBlank(sourceRef)) {
                sourceRefs.add(sourceRef.trim());
            }
        }

        private Entity toEntity() {
            return new Entity(
                    name,
                    name,
                    isBlank(type) ? "未分类" : type,
                    List.copyOf(aliases),
                    List.copyOf(sourceRefs));
        }
    }

    private static final class RelationAccumulator {
        private final String subjectKey;
        private final String predicate;
        private final String objectKey;
        private String evidence = "";
        private String sourceRef = "";

        private RelationAccumulator(String subjectKey, String predicate, String objectKey) {
            this.subjectKey = subjectKey;
            this.predicate = predicate;
            this.objectKey = objectKey;
        }

        private void merge(ExtractedRelation relation) {
            evidence = mergeText(evidence, relation.evidence());
            sourceRef = mergeText(sourceRef, relation.sourceRef());
        }
    }
}
