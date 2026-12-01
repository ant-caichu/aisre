package com.example.knowledgegraph.graph.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 不可变的内存邻接表图：entities + outgoing/incoming 双向索引。 */
public final class KnowledgeGraph {

    private final Map<String, Entity> entities;
    private final Map<String, List<Relation>> outgoing;
    private final Map<String, List<Relation>> incoming;
    private final List<Relation> relations;
    private final Map<String, Integer> typeCounts;

    public KnowledgeGraph(
            Map<String, Entity> entities,
            Map<String, List<Relation>> outgoing,
            Map<String, List<Relation>> incoming,
            List<Relation> relations) {
        this.entities = Collections.unmodifiableMap(new LinkedHashMap<>(entities));
        this.outgoing = copyAdjacency(outgoing);
        this.incoming = copyAdjacency(incoming);
        this.relations = List.copyOf(relations);

        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Entity entity : this.entities.values()) {
            String type = entity.type() == null || entity.type().isBlank()
                    ? "未分类"
                    : entity.type();
            counts.merge(type, 1, Integer::sum);
        }
        this.typeCounts = Collections.unmodifiableMap(counts);
    }

    private static Map<String, List<Relation>> copyAdjacency(
            Map<String, List<Relation>> adjacency) {
        Map<String, List<Relation>> copy = new LinkedHashMap<>();
        adjacency.forEach((key, value) -> copy.put(key, List.copyOf(value)));
        return Collections.unmodifiableMap(copy);
    }

    public Map<String, Entity> entities() {
        return entities;
    }

    public Entity entity(String id) {
        return entities.get(id);
    }

    public List<Relation> outgoing(String id) {
        return outgoing.getOrDefault(id, List.of());
    }

    public List<Relation> incoming(String id) {
        return incoming.getOrDefault(id, List.of());
    }

    public List<Relation> relations() {
        return relations;
    }

    public int entityCount() {
        return entities.size();
    }

    public int relationCount() {
        return relations.size();
    }

    public int degree(String id) {
        return outgoing(id).size() + incoming(id).size();
    }

    public Map<String, Integer> typeCounts() {
        return typeCounts;
    }
}
