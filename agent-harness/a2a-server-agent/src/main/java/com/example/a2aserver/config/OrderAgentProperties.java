package com.example.a2aserver.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code a2a-server.*} 配置：被 A2A 暴露的订单专家 agent 的名称、描述、迭代上限与系统提示词。
 *
 * <p>name/description 同时用于 {@code AgentRunner#getAgentName/getAgentDescription}
 * 与 AgentCard，保持控制台与卡片一致。
 */
@ConfigurationProperties(prefix = "a2a-server")
public record OrderAgentProperties(
        @DefaultValue("order-specialist") String name,
        @DefaultValue("电商订单与物流专家") String description,
        @DefaultValue("5") int maxInters,
        @DefaultValue(
                "你是电商订单与物流专家。回答订单/物流问题必须先调用 find_orders，"
                        + "涉及在途轨迹再调用 query_logistics。工具查不到就如实说明，不要编造。"
                        + "信息足够后用中文一句话给出最终回答。")
                String sysPrompt) {}
