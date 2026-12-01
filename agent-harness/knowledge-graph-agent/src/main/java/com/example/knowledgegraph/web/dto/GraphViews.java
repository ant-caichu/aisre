package com.example.knowledgegraph.web.dto;

import com.example.knowledgegraph.graph.model.Entity;
import com.example.knowledgegraph.graph.model.GraphQueryResult;
import com.example.knowledgegraph.graph.model.KnowledgeGraph;
import com.example.knowledgegraph.graph.model.Relation;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 领域对象 → 展示 DTO。 */
public final class GraphViews {

    private GraphViews() {}

    public static GraphView graph(GraphQueryResult result, KnowledgeGraph graph) {
        Set<String> seedIds = new LinkedHashSet<>();
        for (var match : result.seeds()) {
            seedIds.add(match.entity().id());
        }
        List<GraphNodeView> nodes =
                result.nodes().stream()
                        .map(entity -> node(entity, graph, seedIds.contains(entity.id())))
                        .toList();
        List<GraphEdgeView> edges =
                result.edges().stream().map(relation -> edge(relation, graph)).toList();
        List<GraphPathView> paths =
                result.paths().stream()
                        .map(
                                path ->
                                        new GraphPathView(
                                                path.nodeIds().stream()
                                                        .map(id -> name(graph, id))
                                                        .toList(),
                                                path.edgeIds()))
                        .toList();
        return new GraphView(
                List.copyOf(seedIds),
                nodes,
                edges,
                paths,
                result.truncated(),
                result.hops());
    }

    public static GraphOverviewView overview(KnowledgeGraph graph, int topEntities) {
        GraphStatsView stats = stats(graph, topEntities);
        List<GraphNodeView> nodes =
                graph.entities().values().stream()
                        .map(entity -> node(entity, graph, false))
                        .toList();
        List<GraphEdgeView> edges =
                graph.relations().stream().map(relation -> edge(relation, graph)).toList();
        return new GraphOverviewView(
                stats, new GraphView(List.of(), nodes, edges, List.of(), false, 0));
    }

    public static GraphStatsView stats(KnowledgeGraph graph, int topEntities) {
        List<GraphNodeView> top =
                graph.entities().values().stream()
                        .sorted(
                                Comparator.comparingInt(
                                                (Entity entity) -> graph.degree(entity.id()))
                                        .reversed()
                                        .thenComparing(Entity::name))
                        .limit(Math.max(0, topEntities))
                        .map(entity -> node(entity, graph, false))
                        .toList();
        return new GraphStatsView(
                graph.entityCount(), graph.relationCount(), graph.typeCounts(), top);
    }

    private static GraphNodeView node(Entity entity, KnowledgeGraph graph, boolean seed) {
        return new GraphNodeView(
                entity.id(),
                entity.name(),
                entity.type(),
                entity.aliases(),
                graph.degree(entity.id()),
                seed);
    }

    private static GraphEdgeView edge(Relation relation, KnowledgeGraph graph) {
        return new GraphEdgeView(
                relation.id(),
                name(graph, relation.subjectId()),
                relation.predicate(),
                name(graph, relation.objectId()),
                relation.evidence(),
                relation.sourceRef());
    }

    private static String name(KnowledgeGraph graph, String id) {
        Entity entity = graph.entity(id);
        return entity == null ? id : entity.name();
    }
}
