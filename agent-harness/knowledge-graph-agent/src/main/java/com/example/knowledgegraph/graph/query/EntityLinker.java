package com.example.knowledgegraph.graph.query;

import com.example.knowledgegraph.graph.model.Entity;
import com.example.knowledgegraph.graph.model.EntityMatch;
import com.example.knowledgegraph.graph.model.KnowledgeGraph;
import com.example.knowledgegraph.graph.model.NameNormalizer;
import com.example.knowledgegraph.graph.store.GraphStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 把用户问题链接到图中的实体。
 *
 * <p>先按规范化名称/别名做最长子串扫描；完全没命中时，再用汉字 bigram 重叠做弱匹配。
 * 每次调用基于 {@link GraphStore#current()} 重建索引，图热替换后立即生效。
 */
public final class EntityLinker {

    private final GraphStore store;

    public EntityLinker(GraphStore store) {
        this.store = store;
    }

    public List<EntityMatch> link(String question, int maxSeeds) {
        if (question == null || question.isBlank() || maxSeeds <= 0) {
            return List.of();
        }
        KnowledgeGraph graph = store.current();
        String normalizedQuestion = NameNormalizer.normalize(question);
        if (normalizedQuestion.isEmpty() || graph.entityCount() == 0) {
            return List.of();
        }

        Map<String, Entity> aliasIndex = new LinkedHashMap<>();
        for (Entity entity : graph.entities().values()) {
            String nameKey = NameNormalizer.normalize(entity.name());
            if (!nameKey.isEmpty()) {
                aliasIndex.putIfAbsent(nameKey, entity);
            }
            for (String alias : entity.aliases()) {
                String aliasKey = NameNormalizer.normalize(alias);
                if (!aliasKey.isEmpty()) {
                    aliasIndex.putIfAbsent(aliasKey, entity);
                }
            }
        }
        List<String> keys =
                aliasIndex.keySet().stream()
                        .sorted(Comparator.comparingInt(String::length).reversed())
                        .toList();

        List<EntityMatch> matches = new ArrayList<>();
        Set<String> matchedIds = new LinkedHashSet<>();
        int index = 0;
        while (index < normalizedQuestion.length() && matches.size() < maxSeeds) {
            String matchedKey = null;
            for (String key : keys) {
                if (key.length() <= normalizedQuestion.length() - index
                        && normalizedQuestion.startsWith(key, index)) {
                    matchedKey = key;
                    break;
                }
            }
            if (matchedKey == null) {
                index++;
                continue;
            }
            Entity entity = aliasIndex.get(matchedKey);
            if (matchedIds.add(entity.id())) {
                String method =
                        matchedKey.equals(NameNormalizer.normalize(entity.name()))
                                ? "name"
                                : "alias";
                matches.add(new EntityMatch(entity, matchedKey, method));
            }
            index += matchedKey.length();
        }
        if (!matches.isEmpty()) {
            return List.copyOf(matches);
        }

        Set<String> questionBigrams = BigramTokenizer.bigrams(question);
        if (questionBigrams.isEmpty()) {
            return List.of();
        }
        List<ScoredEntity> scored = new ArrayList<>();
        for (Entity entity : graph.entities().values()) {
            Set<String> entityBigrams = new LinkedHashSet<>(BigramTokenizer.bigrams(entity.name()));
            for (String alias : entity.aliases()) {
                entityBigrams.addAll(BigramTokenizer.bigrams(alias));
            }
            long shared = questionBigrams.stream().filter(entityBigrams::contains).count();
            if (shared > 0) {
                scored.add(new ScoredEntity(entity, shared));
            }
        }
        scored.sort(
                Comparator.comparingLong(ScoredEntity::score)
                        .reversed()
                        .thenComparing(scoredEntity -> scoredEntity.entity().name()));
        return scored.stream()
                .limit(maxSeeds)
                .map(
                        scoredEntity ->
                                new EntityMatch(
                                        scoredEntity.entity(),
                                        scoredEntity.entity().name(),
                                        "bigram"))
                .toList();
    }

    private record ScoredEntity(Entity entity, long score) {}
}
