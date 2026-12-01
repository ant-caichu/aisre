package com.example.evalagent.tools;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 模拟平台规则知识库检索(评测演示用, 仿 multi-agent 的 SearchCorpus 静态语料+关键词计数打分)。
 *
 * <p><b>输出格式:</b> 首行 {@code hits=N}; 其后每行 {@code [doc-id] 标题}; 未命中显式输出 {@code hits=0}。
 * 换成真实 RAG(AGENTIC 模式的 retrieve_knowledge)时保持同样的首行约定即可。
 */
public class SearchKnowledgeTool {

    record Doc(String id, String title, List<String> keywords) {}

    private static final List<Doc> CORPUS =
            List.of(
                    new Doc(
                            "doc-price-guard",
                            "保价与声明价值赔付规则",
                            List.of("保价", "赔付", "丢件", "声明价值")),
                    new Doc(
                            "doc-invoice", "电子发票开具规则", List.of("发票", "开具", "抬头", "电子发票")),
                    new Doc("doc-return", "七天无理由退换货规则", List.of("退货", "换货", "七天", "无理由")),
                    new Doc("doc-timeliness", "配送时效与超时口径", List.of("时效", "超时", "几天", "在途")),
                    new Doc(
                            "doc-tracking",
                            "运单轨迹节点解读口径",
                            List.of("运单", "轨迹", "节点", "到哪", "在途")));

    @Tool(
            name = "search_knowledge",
            description =
                    "检索电商平台规则知识库(保价赔付/发票/退换货/配送时效/运单轨迹口径)。返回首行 hits=命中条数, 其后为命中文档标题",
            readOnly = true)
    public String searchKnowledge(
            @ToolParam(name = "query", description = "检索问题或关键词, 用空格分隔") String query,
            @ToolParam(name = "top_k", description = "最多返回几条, 默认 3") Integer topK) {
        int k = (topK == null || topK <= 0) ? 3 : Math.min(topK, CORPUS.size());
        String q = query == null ? "" : query;
        List<Map.Entry<Doc, Long>> hits =
                CORPUS.stream()
                        .map(d -> Map.entry(d, d.keywords().stream().filter(q::contains).count()))
                        .filter(e -> e.getValue() > 0)
                        .sorted(Comparator.comparingLong(Map.Entry<Doc, Long>::getValue).reversed())
                        .limit(k)
                        .toList();

        StringBuilder sb = new StringBuilder("hits=").append(hits.size());
        for (Map.Entry<Doc, Long> e : hits) {
            sb.append("\n[").append(e.getKey().id()).append("] ").append(e.getKey().title());
        }
        return sb.toString();
    }
}
