package com.example.a2aclient.agent;

import io.agentscope.core.message.Msg;
import java.util.List;
import reactor.core.publisher.Mono;

/**
 * 客户端对远端 agent 的最小抽象：把一组消息发出去并拿到一条回复。
 * 生产实现由 {@link A2aAgentFactory} 基于 A2A {@code A2aAgent} 提供。
 */
@FunctionalInterface
public interface RemoteAgent {

    Mono<Msg> call(List<Msg> msgs);
}
