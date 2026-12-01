package com.example.a2aclient.agent;

/**
 * 每次调用返回一个新的 {@link RemoteAgent}。
 *
 * <p>{@code A2aAgent} 内部有可变请求状态，不能并发复用；按请求新建最稳妥。
 */
@FunctionalInterface
public interface RemoteAgentFactory {

    RemoteAgent create();
}
