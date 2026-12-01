package com.example.a2aclient.config;

import io.a2a.spec.AgentCard;
import io.agentscope.core.a2a.agent.card.AgentCardResolver;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Nacos 发现失败时回退到 well-known。
 *
 * <p>{@code AiFactory.createAiService} 在 Nacos 不可达时通常仍会成功（懒连接），
 * 所以初始化阶段的回退覆盖不到“Nacos 运行中不可达”。这里在第一次
 * {@code getAgentCard} 失败后永久切到 well-known（本进程内不再重试 Nacos），
 * 避免每个请求都等 Nacos 超时。
 */
public class FallbackAgentCardResolver implements AgentCardResolver {

    private static final Logger log = LoggerFactory.getLogger(FallbackAgentCardResolver.class);

    private final AgentCardResolver primary;
    private final AgentCardResolver fallback;
    private final AtomicBoolean primaryFailed = new AtomicBoolean();

    public FallbackAgentCardResolver(AgentCardResolver primary, AgentCardResolver fallback) {
        this.primary = primary;
        this.fallback = fallback;
    }

    @Override
    public AgentCard getAgentCard(String agentName) {
        if (!primaryFailed.get()) {
            try {
                return primary.getAgentCard(agentName);
            } catch (RuntimeException e) {
                if (primaryFailed.compareAndSet(false, true)) {
                    log.warn(
                            "[a2a] Nacos discovery failed; falling back to well-known: {}",
                            e.toString());
                }
            }
        }
        return fallback.getAgentCard(agentName);
    }
}
