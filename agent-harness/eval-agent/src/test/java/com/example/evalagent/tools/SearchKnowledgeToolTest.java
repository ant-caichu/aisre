package com.example.evalagent.tools;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 钉死观测解析所依赖的输出契约: 首行 hits=N, 其后每行 [doc-xxx] 标题。 */
class SearchKnowledgeToolTest {

    private final SearchKnowledgeTool tool = new SearchKnowledgeTool();

    @Test
    void matchedQueryReturnsNonZeroHitsWithDocLines() {
        String out = tool.searchKnowledge("那笔已发货的订单现在到哪了 运单在途中", 3);

        assertThat(out).startsWith("hits=");
        int hits = Integer.parseInt(out.lines().findFirst().orElseThrow().substring("hits=".length()));
        assertThat(hits).isPositive();
        assertThat(out).containsPattern("(?m)^\\[doc-[a-z-]+\\] .+");
    }

    @Test
    void unknownTopicReturnsExplicitZeroHits() {
        String out = tool.searchKnowledge("无人机配送的规则有没有", 3);

        assertThat(out.lines().findFirst()).contains("hits=0");
        assertThat(out).doesNotContain("[doc-");
    }

    @Test
    void topKCapsReturnedDocLines() {
        String out = tool.searchKnowledge("发票 退货 运单 保价 时效 全部规则", 2);

        long docLines = out.lines().filter(l -> l.startsWith("[doc-")).count();
        assertThat(docLines).isLessThanOrEqualTo(2);
    }
}
