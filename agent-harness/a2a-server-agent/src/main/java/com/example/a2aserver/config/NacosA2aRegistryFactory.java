package com.example.a2aserver.config;

import com.alibaba.nacos.api.ai.AiService;
import io.agentscope.core.a2a.server.registry.AgentRegistry;
import io.agentscope.core.nacos.a2a.registry.NacosA2aRegistryProperties;
import io.agentscope.core.nacos.a2a.registry.NacosAgentRegistry;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 构造 {@link NacosAgentRegistry}；任何初始化失败都降级为 {@link NoopAgentRegistry}，
 * 保证应用启动不被 Nacos 拖垮，同时让注册失败在 starter 日志里可见。
 */
final class NacosA2aRegistryFactory {

    private static final Logger log = LoggerFactory.getLogger(NacosA2aRegistryFactory.class);

    private NacosA2aRegistryFactory() {}

    static AgentRegistry create(
            A2aNacosRegistryProperties props, Supplier<AiService> aiServiceSupplier) {
        try {
            AiService aiService = aiServiceSupplier.get();
            if (aiService == null) {
                throw new IllegalStateException("AiFactory returned null AiService");
            }
            return NacosAgentRegistry.builder(aiService)
                    .nacosA2aProperties(
                            NacosA2aRegistryProperties.builder()
                                    .setAsLatest(props.setAsLatest())
                                    .enabledRegisterEndpoint(props.registerEndpoint())
                                    .build())
                    .build();
        } catch (Exception e) {
            log.warn(
                    "[nacos] A2A registry unavailable; registration will fail visibly: {}",
                    e.toString());
            return new NoopAgentRegistry();
        }
    }
}
