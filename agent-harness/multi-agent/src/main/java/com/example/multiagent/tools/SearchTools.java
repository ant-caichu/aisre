package com.example.multiagent.tools;

import com.example.multiagent.tools.SearchCorpus.Doc;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/** searcher 子代理的业务工具: mock 语料的搜索与全文读取。 */
public class SearchTools {

    @Tool(
            name = "web_search",
            description =
                    "检索内部文档库, 返回按相关性排序的命中列表(JSON 数组, 含 doc_id/title/snippet/score)。可用关键词示例: 多智能体、AgentScope、协作、评审、范式、HTML、A2A、SWE-bench",
            readOnly = true)
    public String webSearch(
            @ToolParam(name = "query", description = "检索关键词, 中英文均可") String query,
            @ToolParam(name = "top_k", description = "返回条数, 默认 5") Integer topK) {
        int k = (topK == null || topK <= 0 || topK > 10) ? 5 : topK;
        List<String> hits =
                SearchCorpus.all().stream()
                        .map(d -> new Object[] {d, SearchCorpus.score(d, query)})
                        .filter(p -> (Long) p[1] > 0)
                        .sorted(Comparator.comparingLong((Object[] p) -> -(Long) p[1]))
                        .limit(k)
                        .map(
                                p -> {
                                    Doc d = (Doc) p[0];
                                    String snippet =
                                            d.content()
                                                            .substring(
                                                                    0,
                                                                    Math.min(
                                                                            80,
                                                                            d.content().length()))
                                                    + "…";
                                    return String.format(
                                            "{\"doc_id\":\"%s\",\"title\":\"%s\",\"snippet\":\"%s\",\"score\":%d}",
                                            d.id(), d.title(), snippet, (Long) p[1]);
                                })
                        .collect(Collectors.toList());
        if (hits.isEmpty()) {
            return "无命中: " + query;
        }
        return "[" + String.join(",", hits) + "]";
    }

    @Tool(
            name = "read_document",
            description = "按 doc_id 读取文档全文。doc_id 来自 web_search 命中结果, 例如 doc-001",
            readOnly = true)
    public String readDocument(
            @ToolParam(name = "doc_id", description = "文档 ID, 形如 doc-001") String docId) {
        Doc doc = SearchCorpus.get(docId.trim());
        if (doc == null) {
            return "文档不存在: " + docId;
        }
        return "【" + doc.title() + "】(" + doc.id() + ")\n" + doc.content();
    }
}
