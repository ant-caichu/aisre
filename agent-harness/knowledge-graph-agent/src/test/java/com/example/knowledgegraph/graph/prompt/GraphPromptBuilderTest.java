package com.example.knowledgegraph.graph.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.knowledgegraph.graph.model.Entity;
import com.example.knowledgegraph.graph.model.EntityMatch;
import com.example.knowledgegraph.graph.model.GraphPath;
import com.example.knowledgegraph.graph.model.GraphQueryResult;
import com.example.knowledgegraph.graph.model.Relation;
import java.util.List;
import org.junit.jupiter.api.Test;

class GraphPromptBuilderTest {

    private final GraphPromptBuilder builder = new GraphPromptBuilder();

    private static final Entity PRICE_SERVICE =
            new Entity("保价服务", "保价服务", "服务", List.of("保价"), List.of("s"));
    private static final Entity VALUABLE_ORDER =
            new Entity("高价值订单", "高价值订单", "对象", List.of(), List.of("s"));
    private static final Entity PROOF =
            new Entity("购买凭证", "购买凭证", "凭证", List.of(), List.of("s"));

    private static final Relation APPLIES =
            new Relation(
                    "rel-1",
                    "保价服务",
                    "适用于",
                    "高价值订单",
                    "保价服务适用于高价值订单。",
                    "knowledge/claim.md#s",
                    1.0);
    private static final Relation NEEDS =
            new Relation(
                    "rel-2",
                    "高价值订单",
                    "需要",
                    "购买凭证",
                    "高价值订单需要购买凭证。",
                    "knowledge/claim.md#s",
                    1.0);

    private static GraphQueryResult result() {
        return new GraphQueryResult(
                List.of(new EntityMatch(PRICE_SERVICE, "保价", "alias")),
                List.of(PRICE_SERVICE, VALUABLE_ORDER, PROOF),
                List.of(APPLIES, NEEDS),
                List.of(
                        new GraphPath(List.of("保价服务", "高价值订单"), List.of("rel-1")),
                        new GraphPath(
                                List.of("保价服务", "高价值订单", "购买凭证"),
                                List.of("rel-1", "rel-2"))),
                false,
                2);
    }

    @Test
    void buildsNumberedGraphPromptWithPathsAndCitations() {
        GraphPrompt prompt = builder.build("保价丢件怎么赔？", result());

        assertThat(prompt.text())
                .contains("<knowledge_graph>")
                .contains("实体:")
                .contains("- 保价服务 (服务)")
                .contains("[1] 保价服务 --适用于--> 高价值订单")
                .contains("证据：保价服务适用于高价值订单。")
                .contains("来源：knowledge/claim.md#s")
                .contains("[2] 高价值订单 --需要--> 购买凭证")
                .contains("路径:")
                .contains("保价服务 -> 高价值订单")
                .contains("保价服务 -> 高价值订单 -> 购买凭证")
                .contains("用户问题：保价丢件怎么赔？");

        assertThat(prompt.citations()).hasSize(2);
        GraphCitation first = prompt.citations().get(0);
        assertThat(first.index()).isEqualTo(1);
        assertThat(first.subject()).isEqualTo("保价服务");
        assertThat(first.predicate()).isEqualTo("适用于");
        assertThat(first.object()).isEqualTo("高价值订单");
        assertThat(first.evidence()).isEqualTo("保价服务适用于高价值订单。");
        assertThat(first.source()).isEqualTo("knowledge/claim.md#s");
    }

    @Test
    void noMatchPromptExplainsMissingEntities() {
        GraphPrompt prompt =
                builder.build(
                        "今天天气怎么样？",
                        new GraphQueryResult(
                                List.of(), List.of(), List.of(), List.of(), false, 0));

        assertThat(prompt.text()).contains("（未匹配到知识图谱实体）");
        assertThat(prompt.text()).contains("用户问题：今天天气怎么样？");
        assertThat(prompt.citations()).isEmpty();
    }

    @Test
    void rejectsBlankQuestion() {
        assertThatThrownBy(() -> builder.build("  ", result()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("question");
    }

    @Test
    void rejectsNullResult() {
        assertThatThrownBy(() -> builder.build("问题", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("result");
    }
}
