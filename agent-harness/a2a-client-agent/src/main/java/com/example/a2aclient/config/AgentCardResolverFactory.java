package com.example.a2aclient.config;

import com.alibaba.nacos.api.ai.AiService;
import com.example.a2aclient.config.A2aClientProperties.DiscoveryMode;
import io.agentscope.core.a2a.agent.card.AgentCardResolver;
import io.agentscope.core.a2a.agent.card.WellKnownAgentCardResolver;
import io.agentscope.core.nacos.a2a.discovery.NacosAgentCardResolver;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 按 {@code a2a-client.discovery-mode} 选择卡片来源：
 * <ul>
 *   <li>{@code nacos}：{@link NacosAgentCardResolver}，外层包一层运行时回退；</li>
 *   <li>{@code well-known}：{@link WellKnownAgentCardResolver}。</li>
 * </ul>
 * Nacos 初始化失败（配置错误/类加载问题）时直接回退 well-known，保证应用可启动。
 */
public final class AgentCardResolverFactory {

    private static final Logger log = LoggerFactory.getLogger(AgentCardResolverFactory.class);

    private AgentCardResolverFactory() {}

    public static AgentCardResolver create(
            A2aClientProperties props, Supplier<AiService> aiServiceSupplier) {
        WellKnownAgentCardResolver wellKnown =
                WellKnownAgentCardResolver.builder()
                        .baseUrl(props.serverBaseUrl())
                        .relativeCardPath(props.cardPath())
                        .build();

        if (props.discoveryMode() != DiscoveryMode.NACOS) {
            log.info("[a2a] discovery-mode=well-known; agent card source=well-known");
            return wellKnown;
        }

        try {
            AiService aiService = aiServiceSupplier.get();
            if (aiService == null) {
                throw new IllegalStateException("AiFactory returned null AiService");
            }
            log.info("[a2a] discovery-mode=nacos; agent card source=Nacos");
            return new FallbackAgentCardResolver(new NacosAgentCardResolver(aiService), wellKnown);
        } catch (Exception e) {
            log.warn("[a2a] Nacos discovery init failed; using well-known: {}", e.toString());
            return wellKnown;
        }
    }
}
