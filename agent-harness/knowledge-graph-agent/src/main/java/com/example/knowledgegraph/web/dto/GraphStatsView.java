package com.example.knowledgegraph.web.dto;

import java.util.List;
import java.util.Map;

/** 图统计。 */
public record GraphStatsView(
        int entityCount,
        int relationCount,
        Map<String, Integer> typeCounts,
        List<GraphNodeView> topEntities) {

    public GraphStatsView {
        typeCounts = Map.copyOf(typeCounts);
        topEntities = List.copyOf(topEntities);
    }
}
