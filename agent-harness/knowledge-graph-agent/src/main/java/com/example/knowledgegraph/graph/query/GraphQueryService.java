package com.example.knowledgegraph.graph.query;

import com.example.knowledgegraph.graph.model.Entity;
import com.example.knowledgegraph.graph.model.EntityMatch;
import com.example.knowledgegraph.graph.model.GraphPath;
import com.example.knowledgegraph.graph.model.GraphQueryResult;
import com.example.knowledgegraph.graph.model.KnowledgeGraph;
import com.example.knowledgegraph.graph.model.Relation;
import com.example.knowledgegraph.graph.store.GraphStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 从 seed 实体做 1-2 跳 BFS，返回子图与路径。 */
public final class GraphQueryService {

    private final GraphStore store;
    private final EntityLinker linker;

    public GraphQueryService(GraphStore store, EntityLinker linker) {
        this.store = store;
        this.linker = linker;
    }

    public GraphQueryResult query(
            String question,
            int maxHops,
            int maxSeeds,
            int maxNodes,
            int maxEdges,
            int maxPaths) {
        List<EntityMatch> seeds = linker.link(question, maxSeeds);
        if (seeds.isEmpty()) {
            return new GraphQueryResult(
                    List.of(), List.of(), List.of(), List.of(), false, 0);
        }

        KnowledgeGraph graph = store.current();
        Map<String, Entity> nodes = new LinkedHashMap<>();
        LinkedHashSet<String> frontier = new LinkedHashSet<>();
        for (EntityMatch seed : seeds) {
            if (nodes.size() >= maxNodes) {
                break;
            }
            nodes.put(seed.entity().id(), seed.entity());
            frontier.add(seed.entity().id());
        }

        Map<String, Relation> edges = new LinkedHashMap<>();
        Map<String, String> parentNode = new LinkedHashMap<>();
        Map<String, String> parentEdge = new LinkedHashMap<>();
        boolean truncated = false;
        int hops = 0;

        outer:
        for (int hop = 1; hop <= maxHops && !frontier.isEmpty(); hop++) {
            LinkedHashSet<String> next = new LinkedHashSet<>();
            for (String nodeId : frontier) {
                List<Relation> incident = new ArrayList<>(graph.outgoing(nodeId));
                incident.addAll(graph.incoming(nodeId));
                incident.sort(Comparator.comparing(Relation::id));
                for (Relation relation : incident) {
                    if (edges.containsKey(relation.id())) {
                        continue;
                    }
                    if (edges.size() >= maxEdges) {
                        truncated = true;
                        break outer;
                    }
                    edges.put(relation.id(), relation);
                    String neighbor =
                            relation.subjectId().equals(nodeId)
                                    ? relation.objectId()
                                    : relation.subjectId();
                    if (nodes.containsKey(neighbor)) {
                        continue;
                    }
                    if (nodes.size() >= maxNodes) {
                        truncated = true;
                        break outer;
                    }
                    Entity entity = graph.entity(neighbor);
                    if (entity == null) {
                        continue;
                    }
                    nodes.put(neighbor, entity);
                    parentNode.put(neighbor, nodeId);
                    parentEdge.put(neighbor, relation.id());
                    next.add(neighbor);
                }
            }
            hops = hop;
            frontier = next;
        }

        List<GraphPath> paths = new ArrayList<>();
        if (maxPaths > 0) {
            for (String nodeId : nodes.keySet()) {
                if (!parentEdge.containsKey(nodeId)) {
                    continue;
                }
                LinkedList<String> pathNodes = new LinkedList<>();
                LinkedList<String> pathEdges = new LinkedList<>();
                String current = nodeId;
                Set<String> guard = new HashSet<>();
                while (parentEdge.containsKey(current) && guard.add(current)) {
                    pathNodes.addFirst(current);
                    pathEdges.addFirst(parentEdge.get(current));
                    current = parentNode.get(current);
                }
                pathNodes.addFirst(current);
                paths.add(new GraphPath(pathNodes, pathEdges));
                if (paths.size() >= maxPaths) {
                    break;
                }
            }
        }

        return new GraphQueryResult(
                seeds,
                List.copyOf(nodes.values()),
                List.copyOf(edges.values()),
                List.copyOf(paths),
                truncated,
                hops);
    }
}
