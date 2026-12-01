package com.example.multiagent.tools;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * mock 语料库: 主题簇"多智能体协作/Agent 框架"(8 篇) + 干扰簇(2 篇)。
 * 演示"最新进展"类目标时可命中; 干扰项保证搜索有真实的筛除过程可看。
 * 换成真实检索(ES/向量库/web API)时, 只需把 hit/read 两个方法改为远程调用。
 */
public final class SearchCorpus {

    public record Doc(String id, String title, String content) {}

    private static final Map<String, Doc> DOCS = new LinkedHashMap<>();

    static {
        add(
                "doc-001",
                "AgentScope Java 2.0 发布: 面向生产分布式智能体",
                "AgentScope Java 2.0 于 2026 年 7 月 GA, 定位从对话框架转向生产级智能体运行时: "
                        + "事件流(streamEvents 32 类 AgentEvent)、中间件(Middleware 取代 Hook)、"
                        + "按 (userId, sessionId) 槽位的 AgentState 持久化、子代理以 SubAgentTool 注册为工具并支持事件回流。"
                        + "2.0 强调可控性: 人在环节、权限引擎与可观测性成为一等公民。");
        add(
                "doc-002",
                "多智能体协作的三种主干范式对比",
                "业界共识逐渐收敛为三类: ReAct(边想边做, 适合动态工具场景)、Plan-and-Execute"
                        + "(先谋后动, 计划可审计可批准, 适合流程化任务)、Multi-Agent 协作(角色分工,"
                        + " 协调者派发, 评审回路保质量)。对比结论: 范式选择取决于任务可分解性与出错代价,"
                        + " 副作用大的场景优先后两者的人工审批与审查环节。");
        add(
                "doc-003",
                "Coordinator 模式: 主从架构的工程要点",
                "协调者模式(Coordinator/Specialist)关键工程点: ① 子代理上下文隔离, 任务简报必须自包含;"
                        + " ② 事件按 source 路径归并到单一可观测流; ③ 每个子调用用工厂新建实例避免线程安全问题;"
                        + " ④ 审查回路限制轮数防死循环; ⑤ 子代理产物以工具结果回传, 长度需要摘要策略。");
        add(
                "doc-004",
                "LLM 评审回路(Reviewer Loop)实践",
                "生成-评审分离显著提升报告类任务质量: 评审员以固定裁决格式(PASS/REVISE+编号意见)"
                        + "输出, 可将下游解析成功率提到接近 100%; 两轮上限内收益递减, 第三轮起成本高于价值;"
                        + " 评审意见逐字回传写手比转述更有效。");
        add(
                "doc-005",
                "多智能体在软件工程任务中的评测",
                "SWE-bench 类评测显示: 多智能体流水线(检索→计划→编码→测试→评审)相比单体 agent"
                        + " 在长链路任务上完成率更高, 主要收益来自角色专注带来的提示词精简与失败隔离;"
                        + " 代价是 token 开销 2-4 倍与端到端延迟上升。");
        add(
                "doc-006",
                "A2A 与互操作协议",
                "2026 年智能体互操作进展: Google A2A 协议进入主流框架(AgentScope Java 提供 a2a"
                        + " client/server starter), MCP 统一工具侧接入; 跨进程子代理通过 AgentProtocol"
                        + " 任务通道暴露, 远端子代理与本地 SubAgentTool 在框架 API 上同构。");
        add(
                "doc-007",
                "Agent 报告生成的输出工程",
                "把智能体产出直接渲染成单文件 HTML(内联 CSS、无外部依赖)是低摩擦交付形态:"
                        + " 浏览器可开、可嵌入、可离线归档; 常见坑是模型输出带 markdown 围栏或前言,"
                        + " 需要系统提示词硬约束(首行 DOCTYPE、只输出 HTML)加落盘前的宽松清洗。");
        add(
                "doc-008",
                "检索增强与语料可信度",
                "多智能体写作流水线中, 检索员输出的材料带出处 id 是让评审员可核对的关键;"
                        + " 无出处的要点会被评审判为超纲。经验: 每条事实句一个引用, 摘要片段保留关键词原形"
                        + " 以便评审做一致性比对。");
        add(
                "doc-101",
                "手冲咖啡水温与研磨度指南",
                "干扰项文档: 手冲咖啡建议水温 88-92 摄氏度, 中细研磨; 粉水比 1:15 起。与智能体无关。");
        add(
                "doc-102",
                "马拉松赛前训练计划示例",
                "干扰项文档: 赛前两周减量, 长距离配速比目标配速慢 15-30 秒每公里。与智能体无关。");
    }

    private static void add(String id, String title, String content) {
        DOCS.put(id, new Doc(id, title, content));
    }

    public static List<Doc> all() {
        return List.copyOf(DOCS.values());
    }

    public static Doc get(String id) {
        return DOCS.get(id);
    }

    /** 简易相关性打分: 标题命中权重 3, 正文命中权重 1(query 按空白分词)。 */
    public static long score(Doc doc, String query) {
        String q = query.toLowerCase();
        long s = 0;
        String title = doc.title().toLowerCase();
        String body = doc.content().toLowerCase();
        for (String token : q.split("\\s+")) {
            if (token.isBlank()) {
                continue;
            }
            if (title.contains(token)) {
                s += 3;
            }
            if (body.contains(token)) {
                s += 1;
            }
            // 中文查询常无空格, 整串再匹配一次
            if (q.length() > 1) {
                if (title.contains(q)) {
                    s += 2;
                }
                if (body.contains(q)) {
                    s += 1;
                }
            }
        }
        return s;
    }
}
