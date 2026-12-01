package com.example.knowledgereasoning.knowledge.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.knowledgereasoning.knowledge.model.KnowledgeChunk;
import com.example.knowledgereasoning.knowledge.model.RetrievalHit;
import java.util.List;
import org.junit.jupiter.api.Test;

class Bm25KeywordRetrieverTest {

    private static KnowledgeChunk chunk(
            String docId, int index, String title, String section, List<String> keywords,
            String content) {
        return new KnowledgeChunk(
                docId + "#" + index,
                docId,
                title,
                section,
                "knowledge/" + docId + ".md#" + section,
                keywords,
                content);
    }

    private static List<KnowledgeChunk> corpus() {
        return List.of(
                chunk(
                        "price-guard", 1, "保价与声明价值赔付规则", "赔付标准",
                        List.of("保价", "赔付", "丢件", "声明价值"),
                        "保价快件发生丢件或全损时，按声明价值赔付，最高不超过声明价值本身。"),
                chunk(
                        "invoice", 1, "电子发票开具规则", "抬头与税号",
                        List.of("发票", "抬头", "税号"),
                        "企业抬头必须填写完整企业名称和纳税人识别号。"),
                chunk(
                        "return", 1, "七天无理由退换货规则", "不适用商品",
                        List.of("退货", "七天", "无理由"),
                        "定制类商品、鲜活易腐商品不支持七天无理由退货。"),
                chunk(
                        "timeliness", 1, "配送时效与超时口径", "超时判定",
                        List.of("时效", "超时", "配送"),
                        "超过承诺时效 24 小时仍未送达的，可判定为超时。"),
                chunk(
                        "tracking", 1, "运单轨迹节点解读口径", "常见节点",
                        List.of("运单", "轨迹", "节点"),
                        "运输中表示快件在分拨中心或干线运输。"));
    }

    private final Bm25KeywordRetriever retriever = new Bm25KeywordRetriever(corpus());

    @Test
    void ranksPriceGuardFirstForPriceAndLostQuery() {
        List<RetrievalHit> hits = retriever.retrieve("保价丢件怎么赔", 3);

        assertThat(hits).isNotEmpty();
        assertThat(hits.get(0).chunk().docId()).isEqualTo("price-guard");
        assertThat(hits.get(0).score()).isGreaterThan(0);
        assertThat(hits.get(0).matchedTerms()).contains("保价", "丢件");
    }

    @Test
    void topKClampsResultSize() {
        assertThat(retriever.retrieve("发票 抬头", 1)).hasSize(1);
        assertThat(retriever.retrieve("发票 抬头", 1).get(0).chunk().docId())
                .isEqualTo("invoice");
        assertThat(retriever.retrieve("发票", 0)).isEmpty();
        assertThat(retriever.retrieve("发票", -3)).isEmpty();
    }

    @Test
    void returnsEmptyWhenNoSharedTerm() {
        assertThat(retriever.retrieve("今天天气怎么样", 3)).isEmpty();
    }

    @Test
    void returnsEmptyForBlankQuery() {
        assertThat(retriever.retrieve("   ", 3)).isEmpty();
        assertThat(retriever.retrieve(null, 3)).isEmpty();
    }

    @Test
    void breaksScoreTiesByChunkId() {
        KnowledgeChunk b = chunk("b", 1, "同一个标题", "正文", List.of(), "重复内容");
        KnowledgeChunk a = chunk("a", 1, "同一个标题", "正文", List.of(), "重复内容");
        Bm25KeywordRetriever tieRetriever = new Bm25KeywordRetriever(List.of(b, a));

        List<RetrievalHit> hits = tieRetriever.retrieve("重复内容", 10);

        assertThat(hits).extracting(hit -> hit.chunk().chunkId())
                .containsExactly("a#1", "b#1");
    }

    @Test
    void filtersHitsBelowMinScore() {
        Bm25KeywordRetriever strict = new Bm25KeywordRetriever(corpus(), 100.0);

        assertThat(strict.retrieve("保价丢件", 3)).isEmpty();
    }

    @Test
    void matchedTermsAreQueryTokensPresentInChunk() {
        List<RetrievalHit> hits = retriever.retrieve("电子发票抬头", 3);

        assertThat(hits).isNotEmpty();
        assertThat(hits.get(0).chunk().docId()).isEqualTo("invoice");
        assertThat(hits.get(0).matchedTerms()).contains("发票", "抬头");
    }

    @Test
    void tokenizesChineseIntoBigrams() {
        assertThat(ChineseTextTokenizer.tokenize("保价丢件"))
                .containsExactly("保价", "价丢", "丢件");
    }

    @Test
    void punctuationSeparatesChineseRuns() {
        assertThat(ChineseTextTokenizer.tokenize("保价，丢件"))
                .containsExactly("保价", "丢件");
    }

    @Test
    void keepsAsciiWordsAndLowercasesThem() {
        assertThat(ChineseTextTokenizer.tokenize("API v2 电子"))
                .containsExactly("api", "v2", "电子");
    }

    @Test
    void singleChineseCharacterBecomesUnigram() {
        assertThat(ChineseTextTokenizer.tokenize("票")).containsExactly("票");
    }
}
