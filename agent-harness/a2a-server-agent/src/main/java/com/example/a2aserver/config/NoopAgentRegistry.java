package com.example.a2aserver.config;

import io.agentscope.core.a2a.server.registry.AgentRegistry;
import io.agentscope.core.a2a.server.transport.TransportProperties;
import io.a2a.spec.AgentCard;
import java.util.List;

/**
 * Nacos 初始化失败时的占位 registry。
 *
 * <p>{@code registryName()} 会被 starter 在 try 之外调用，必须不抛异常；
 * {@code register()} 故意抛异常，让 {@code AgentRegistryService} 记录一次可见的失败，
 * 而不是伪装成注册成功。应用启动不会因此中断。
 */
final class NoopAgentRegistry implements AgentRegistry {

    private static final String NAME = "Nacos(unavailable)";

    @Override
    public String registryName() {
        return NAME;
    }

    @Override
    public void register(AgentCard agentCard, List<TransportProperties> transportProperties) {
        throw new IllegalStateException(
                "Nacos registry unavailable; agent card was not registered");
    }
}
