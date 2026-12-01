package com.example.knowledgegraph.graph.prompt;

import com.example.knowledgegraph.graph.model.Entity;
import com.example.knowledgegraph.graph.model.GraphPath;
import com.example.knowledgegraph.graph.model.GraphQueryResult;
import com.example.knowledgegraph.graph.model.Relation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把图查询结果序列化成带编号事实的 prompt。
 *
 * <p>模型只看到实体、编号关系、证据/来源与路径，不看到 score/BFS 细节。
 */
public final class GraphPromptBuilder {

    public GraphPrompt build(String question, GraphQueryResult result) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question must not be blank");
        }
        if (result == null) {
            throw new IllegalArgumentException("result must not be null");
        }

        StringBuilder text = new StringBuilder("<knowledge_graph>\n");
        List<GraphCitation> citations = new ArrayList<>();

        if (result.seeds().isEmpty()) {
            text.append("（未匹配到知识图谱实体）\n");
        } else {
            Map<String, String> idToName = new LinkedHashMap<>();
            for (Entity entity : result.nodes()) {
                idToName.put(entity.id(), entity.name());
            }

            text.append("实体:\n");
            for (Entity entity : result.nodes()) {
                text.append("- ").append(entity.name()).append(" (").append(entity.type()).append(")\n");
            }

            text.append("\n关系:\n");
            int index = 0;
            for (Relation relation : result.edges()) {
                int citationIndex = ++index;
                String subject =
                        idToName.getOrDefault(relation.subjectId(), relation.subjectId());
                String object = idToName.getOrDefault(relation.objectId(), relation.objectId());
                text.append('[')
                        .append(citationIndex)
                        .append("] ")
                        .append(subject)
                        .append(" --")
                        .append(relation.predicate())
                        .append("--> ")
                        .append(object)
                        .append(" | 证据：")
                        .append(nullToEmpty(relation.evidence()))
                        .append(" | 来源：")
                        .append(nullToEmpty(relation.sourceRef()))
                        .append('\n');
                citations.add(
                        new GraphCitation(
                                citationIndex,
                                subject,
                                relation.predicate(),
                                object,
                                relation.evidence(),
                                relation.sourceRef()));
            }

            if (!result.paths().isEmpty()) {
                text.append("\n路径:\n");
                for (GraphPath path : result.paths()) {
                    text.append(
                                    String.join(
                                            " -> ",
                                            path.nodeIds().stream()
                                                    .map(id -> idToName.getOrDefault(id, id))
                                                    .toList()))
                            .append('\n');
                }
            }
        }

        text.append("</knowledge_graph>\n\n用户问题：").append(question.trim());
        return new GraphPrompt(text.toString(), List.copyOf(citations));
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
