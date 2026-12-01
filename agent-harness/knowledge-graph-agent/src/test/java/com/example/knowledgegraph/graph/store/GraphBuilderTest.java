package com.example.knowledgegraph.graph.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.knowledgegraph.graph.extract.ExtractedEntity;
import com.example.knowledgegraph.graph.extract.ExtractedRelation;
import com.example.knowledgegraph.graph.model.Entity;
import com.example.knowledgegraph.graph.model.KnowledgeGraph;
import com.example.knowledgegraph.graph.model.Relation;
import java.util.List;
import org.junit.jupiter.api.Test;

class GraphBuilderTest {

    private final GraphBuilder builder = new GraphBuilder();

    private static List<ExtractedEntity> entities() {
        return List.of(
                new ExtractedEntity("保价服务", "服务", List.of("保价")),
                new ExtractedEntity("保价服务", "服务", List.of("保价险")),
                new ExtractedEntity("高价值订单", "对象", List.of()));
    }

    @Test
    void mergesDuplicateEntitiesAndRelations() {
        List<ExtractedRelation> relations =
                List.of(
                        new ExtractedRelation(
                                "保价服务", "适用于", "高价值订单",
                                "证据1", "knowledge/a.md#1"),
                        new ExtractedRelation(
                                "保价", "适用于", "高价值订单",
                                "证据2", "knowledge/b.md#2"));

        KnowledgeGraph graph = builder.build(entities(), relations);

        assertThat(graph.entityCount()).isEqualTo(2);
        assertThat(graph.relationCount()).isEqualTo(1);
        Entity service = graph.entity("保价服务");
        assertThat(service).isNotNull();
        assertThat(service.aliases()).contains("保价", "保价险");

        Relation relation = graph.relations().get(0);
        assertThat(relation.subjectId()).isEqualTo("保价服务");
        assertThat(relation.objectId()).isEqualTo("高价值订单");
        assertThat(relation.predicate()).isEqualTo("适用于");
        assertThat(relation.evidence()).contains("证据1").contains("证据2");
        assertThat(relation.sourceRef())
                .contains("knowledge/a.md#1")
                .contains("knowledge/b.md#2");

        assertThat(graph.outgoing("保价服务")).hasSize(1);
        assertThat(graph.incoming("高价值订单")).hasSize(1);
        assertThat(graph.degree("保价服务")).isEqualTo(1);
        assertThat(graph.degree("高价值订单")).isEqualTo(1);
        assertThat(graph.typeCounts()).containsEntry("服务", 1).containsEntry("对象", 1);
    }

    @Test
    void dropsDanglingRelations() {
        KnowledgeGraph graph =
                builder.build(
                        List.of(new ExtractedEntity("保价服务", "服务", List.of())),
                        List.of(
                                new ExtractedRelation(
                                        "保价服务", "触发", "不存在",
                                        "证据", "knowledge/a.md#1")));

        assertThat(graph.entityCount()).isEqualTo(1);
        assertThat(graph.relationCount()).isZero();
        assertThat(graph.outgoing("保价服务")).isEmpty();
    }

    @Test
    void relationIdsAreStableAcrossBuilds() {
        List<ExtractedEntity> entities =
                List.of(
                        new ExtractedEntity("保价服务", "服务", List.of()),
                        new ExtractedEntity("高价值订单", "对象", List.of()),
                        new ExtractedEntity("购买凭证", "凭证", List.of()));
        List<ExtractedRelation> relations =
                List.of(
                        new ExtractedRelation(
                                "高价值订单", "需要", "购买凭证", "e2", "s2"),
                        new ExtractedRelation(
                                "保价服务", "适用于", "高价值订单", "e1", "s1"));

        KnowledgeGraph first = builder.build(entities, relations);
        KnowledgeGraph second = builder.build(entities, relations);

        assertThat(first.relations()).extracting(Relation::id)
                .containsExactly("rel-1", "rel-2");
        assertThat(second.relations()).extracting(Relation::id)
                .containsExactly("rel-1", "rel-2");
        assertThat(second.relations()).extracting(Relation::subjectId)
                .isEqualTo(first.relations().stream().map(Relation::subjectId).toList());
    }

    @Test
    void resolvesRelationEndpointsByAlias() {
        KnowledgeGraph graph =
                builder.build(
                        List.of(
                                new ExtractedEntity("保价服务", "服务", List.of("保价")),
                                new ExtractedEntity("高价值订单", "对象", List.of())),
                        List.of(
                                new ExtractedRelation(
                                        "保价", "适用于", "高价值订单",
                                        "证据", "knowledge/a.md#1")));

        assertThat(graph.relationCount()).isEqualTo(1);
        assertThat(graph.relations().get(0).subjectId()).isEqualTo("保价服务");
    }

    @Test
    void graphStoreReplacesGraph() {
        KnowledgeGraph first =
                builder.build(
                        List.of(new ExtractedEntity("保价服务", "服务", List.of())),
                        List.of());
        KnowledgeGraph second =
                builder.build(
                        List.of(new ExtractedEntity("电子发票", "单据", List.of())),
                        List.of());

        GraphStore store = new GraphStore(first);
        assertThat(store.current()).isSameAs(first);

        store.replace(second);
        assertThat(store.current()).isSameAs(second);
    }
}
