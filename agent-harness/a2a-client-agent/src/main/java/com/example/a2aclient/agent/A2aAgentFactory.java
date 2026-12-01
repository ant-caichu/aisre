package com.example.a2aclient.agent;

import com.example.a2aclient.config.A2aClientProperties;
import io.agentscope.core.a2a.agent.A2aAgent;
import io.agentscope.core.a2a.agent.card.AgentCardResolver;

/**
 * 基于官方 A2A 扩展构建远端代理。
 *
 * <p>{@code A2aAgent.build()} 会同步拉取 AgentCard（阻塞 HTTP），因此调用方必须放在
 * 非事件循环线程（见 {@code A2aClientService} 的 boundedElastic）。
 */
public class A2aAgentFactory implements RemoteAgentFactory {

    private final A2aClientProperties props;
    private final AgentCardResolver agentCardResolver;

    public A2aAgentFactory(A2aClientProperties props, AgentCardResolver agentCardResolver) {
        this.props = props;
        this.agentCardResolver = agentCardResolver;
    }

    @Override
    public RemoteAgent create() {
        A2aAgent agent =
                A2aAgent.builder()
                        .name(props.remoteAgentName())
                        .agentCardResolver(agentCardResolver)
                        .checkRunning(false)
                        .build();
        return agent::call;
    }
}
