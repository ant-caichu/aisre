package com.example.knowledgegraph.graph.extract;

import com.example.knowledgegraph.graph.model.NameNormalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 规则抽取用的实体词典：规范名、类型、别名。 */
public final class EntityDictionary {

    public record Entry(String name, String type, List<String> aliases) {
        public Entry {
            aliases = List.copyOf(aliases);
        }
    }

    /** 文本中的一个实体提及及其位置，供规则抽取切分主语/宾语。 */
    public record Mention(Entry entry, int start, int end) {}

    private record Term(Entry entry, String text) {}

    private final List<Entry> entries;
    private final List<Term> terms;
    private final Map<String, Entry> exactIndex;

    public EntityDictionary(List<Entry> entries) {
        this.entries = List.copyOf(entries);
        List<Term> allTerms = new ArrayList<>();
        Map<String, Entry> index = new LinkedHashMap<>();
        for (Entry entry : this.entries) {
            addTerm(allTerms, index, entry, entry.name());
            for (String alias : entry.aliases()) {
                addTerm(allTerms, index, entry, alias);
            }
        }
        allTerms.sort(
                Comparator.comparingInt((Term term) -> term.text().length()).reversed());
        this.terms = List.copyOf(allTerms);
        this.exactIndex = Map.copyOf(index);
    }

    private static void addTerm(
            List<Term> terms, Map<String, Entry> index, Entry entry, String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        String trimmed = text.trim();
        String normalized = NameNormalizer.normalize(trimmed);
        if (normalized.isEmpty()) {
            return;
        }
        terms.add(new Term(entry, trimmed));
        index.putIfAbsent(normalized, entry);
    }

    public List<Entry> entries() {
        return entries;
    }

    public static EntityDictionary defaults() {
        return new EntityDictionary(
                List.of(
                        new Entry("保价服务", "服务", List.of("保价")),
                        new Entry("未保价", "状态", List.of()),
                        new Entry("高价值订单", "对象", List.of()),
                        new Entry("声明价值", "概念", List.of()),
                        new Entry("丢件", "事件", List.of()),
                        new Entry("全损", "事件", List.of()),
                        new Entry("保价赔付", "动作", List.of()),
                        new Entry("购买凭证", "凭证", List.of()),
                        new Entry("运费", "费用", List.of()),
                        new Entry("电子发票", "单据", List.of("发票")),
                        new Entry("抬头", "属性", List.of()),
                        new Entry("税号", "属性", List.of()),
                        new Entry("抬头错误", "事件", List.of()),
                        new Entry("红冲", "动作", List.of()),
                        new Entry("重开", "动作", List.of()),
                        new Entry("七天无理由", "规则", List.of()),
                        new Entry("商品完好", "状态", List.of()),
                        new Entry("定制商品", "商品", List.of()),
                        new Entry("鲜活易腐商品", "商品", List.of()),
                        new Entry("退货", "动作", List.of()),
                        new Entry("退款", "动作", List.of()),
                        new Entry("优惠券", "凭证", List.of()),
                        new Entry("运费险", "凭证", List.of()),
                        new Entry("配送时效", "概念", List.of()),
                        new Entry("超时", "事件", List.of()),
                        new Entry("补偿", "动作", List.of()),
                        new Entry("异常件", "事件", List.of()),
                        new Entry("查件", "动作", List.of()),
                        new Entry("运单", "对象", List.of()),
                        new Entry("轨迹", "信息", List.of()),
                        new Entry("订单", "对象", List.of()),
                        new Entry("plus会员", "角色", List.of()),
                        new Entry("签收", "动作", List.of()),
                        new Entry("揽收", "动作", List.of()),
                        new Entry("企业名称", "属性", List.of()),
                        new Entry("纳税人识别号", "属性", List.of())));
    }

    public Optional<Entry> find(String text) {
        String key = NameNormalizer.normalize(text);
        if (key.isEmpty()) {
            return Optional.empty();
        }
        return Optional.ofNullable(exactIndex.get(key));
    }

    public List<Entry> findMentions(String text) {
        return findMentionSpans(text).stream().map(Mention::entry).toList();
    }

    /**
     * 按“最长匹配优先、从左到右”扫描文本，返回每个实体提及及位置。
     *
     * <p>例如“未保价”会优先匹配“未保价”，而不是内部的别名“保价”。
     */
    public List<Mention> findMentionSpans(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<Mention> mentions = new ArrayList<>();
        int index = 0;
        while (index < text.length()) {
            Term matched = null;
            for (Term term : terms) {
                if (text.regionMatches(true, index, term.text(), 0, term.text().length())) {
                    matched = term;
                    break;
                }
            }
            if (matched == null) {
                index++;
                continue;
            }
            mentions.add(
                    new Mention(matched.entry(), index, index + matched.text().length()));
            index += matched.text().length();
        }
        return mentions;
    }
}
