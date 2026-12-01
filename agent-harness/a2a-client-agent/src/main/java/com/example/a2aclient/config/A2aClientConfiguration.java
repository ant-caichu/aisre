package com.example.a2aclient.config;

import com.alibaba.nacos.api.ai.AiFactory;
import com.alibaba.nacos.api.ai.AiService;
import com.alibaba.nacos.api.exception.NacosException;
import com.example.a2aclient.agent.A2aAgentFactory;
import com.example.a2aclient.agent.RemoteAgentFactory;
import io.agentscope.core.a2a.agent.card.AgentCardResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/**
 * 远端 A2A agent 的发现与代理工厂。
 *
 * <p>{@code discovery-mode=nacos} 时创建一个懒加载的 {@link AiService}，
 * 供 {@link AgentCardResolverFactory} 构造 Nacos 卡片解析器；well-known 模式下
 * 不创建任何 Nacos 客户端。
 */
@Configuration
public class A2aClientConfiguration {

    @Bean(destroyMethod = "shutdown")
    @Lazy
    @ConditionalOnProperty(
            prefix = "a2a-client",
            name = "discovery-mode",
            havingValue = "nacos",
            matchIfMissing = true)
    public AiService a2aNacosAiService(A2aClientProperties props) throws NacosException {
        return AiFactory.createAiService(props.nacos().toNacosProperties());
    }

    @Bean
    public AgentCardResolver agentCardResolver(
            A2aClientProperties props, ObjectProvider<AiService> aiServiceProvider) {
        return AgentCardResolverFactory.create(props, aiServiceProvider::getObject);
    }

    @Bean
    public RemoteAgentFactory remoteAgentFactory(
            A2aClientProperties props, AgentCardResolver agentCardResolver) {
        return new A2aAgentFactory(props, agentCardResolver);
    }
}
