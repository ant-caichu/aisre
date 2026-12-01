package com.example.a2aclient.service;

/**
 * 远端 A2A 任务以非 COMPLETED 状态结束。
 *
 * <p>{@code A2aAgent.call(...)} 在任务失败时不会抛异常，而是返回一条内容为
 * {@code "A2A task ended with state: FAILED, ..."} 的消息；这里把它显式转为异常，
 * 以便控制器映射 502、span 标记 ERROR。
 */
public class RemoteTaskException extends RuntimeException {

    public RemoteTaskException(String message) {
        super(message);
    }
}
