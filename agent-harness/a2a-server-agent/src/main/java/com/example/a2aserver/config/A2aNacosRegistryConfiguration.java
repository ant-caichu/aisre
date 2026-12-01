package com.example.a2aserver.config;

import com.alibaba.nacos.api.ai.AiFactory;
import com.alibaba.nacos.api.ai.AiService;
import com.alibaba.nacos.api.exception.NacosException;
import io.agentscope.core.a2a.server.registry.AgentRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/**
 * 把 A2A 服务端接入 Nacos 3。
 *
 * <p>starter 会在 {@code ApplicationReadyEvent} 时把 AgentCard 与 JSON-RPC 端点交给所有
 * {@link AgentRegistry} bean。这里提供一个 Nacos registry：
 * <ul>
 *   <li>{@code enabled=false} 时整个配置类不生效（不产生 bean，避免空/无效注册）；</li>
 *   <li>Nacos 初始化失败时用 {@link NoopAgentRegistry} 兜底，应用仍可启动。</li>
 * </ul>
 */
@Configuration
@EnableConfigurationProperties(A2aNacosRegistryProperties.class)
@ConditionalOnProperty(
        prefix = "a2a-registry.nacos",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
public class A2aNacosRegistryConfiguration {

    @Bean(destroyMethod = "shutdown")
    @Lazy
    public AiService a2aNacosAiService(A2aNacosRegistryProperties props) throws NacosException {
        return AiFactory.createAiService(props.toNacosProperties());
    }

    @Bean
    public AgentRegistry nacosAgentRegistry(
            A2aNacosRegistryProperties props, ObjectProvider<AiService> aiServiceProvider) {
        return NacosA2aRegistryFactory.create(props, aiServiceProvider::getObject);
    }
}
