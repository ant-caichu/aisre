package com.example.knowledgegraph.graph.store;

import com.example.knowledgegraph.graph.model.KnowledgeGraph;

/** 持有当前图，支持运行时重建后热替换。 */
public final class GraphStore {

    private volatile KnowledgeGraph graph;

    public GraphStore(KnowledgeGraph graph) {
        replace(graph);
    }

    public KnowledgeGraph current() {
        return graph;
    }

    public void replace(KnowledgeGraph graph) {
        if (graph == null) {
            throw new IllegalArgumentException("graph must not be null");
        }
        this.graph = graph;
    }
}
