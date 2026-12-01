package com.example.knowledgegraph.web.dto;

/** /api/graph 响应：统计 + 整图。 */
public record GraphOverviewView(GraphStatsView stats, GraphView graph) {}
