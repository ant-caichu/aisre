package com.example.evalagent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * eval.* 配置。max-iters 默认 3，控制 Agent 最大迭代轮数;
 * 缺失时 @DefaultValue 兜底, 避免绑成 0 导致第一轮即熔断(教训同 react-agent)。
 */
@ConfigurationProperties(prefix = "eval")
public record EvalProperties(
        @DefaultValue("3") int maxIters,
        @DefaultValue(
                "你是电商客服助理。回答任何订单/物流问题必须严格按两步: 第一步: 先调用 search_knowledge"
                        + " 检索平台规则知识库, 了解该问题相关的规则口径; 第二步: 调用 find_orders 找到订单和运单号,"
                        + " 涉及在途轨迹再调用 query_logistics 查轨迹。工具返回查不到就如实说, 不要编造。"
                        + " 信息足够后用中文一句话给出最终回答。")
                String sysPrompt) {}
