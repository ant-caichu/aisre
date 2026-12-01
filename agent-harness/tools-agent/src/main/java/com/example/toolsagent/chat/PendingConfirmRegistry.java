package com.example.toolsagent.chat;

import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolCallState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.util.MessageUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 当前进程内的待审批工具调用缓存。
 *
 * <p>框架的 {@code RequireUserConfirmEvent} 只带 ToolUseBlock 快照；恢复时必须把同一个
 * ToolUseBlock 放回 {@code ConfirmResult}，所以应用侧要保存到用户点击审批为止。
 * 进程重启后内存缓存为空时，用 {@link #findAsking(AgentState)} 从持久化状态兜底。
 */
@Component
public class PendingConfirmRegistry {

    public record Pending(String replyId, List<ToolUseBlock> toolCalls) {}

    private final ConcurrentHashMap<String, Pending> pending = new ConcurrentHashMap<>();

    public void put(String userId, String sessionId, String replyId, List<ToolUseBlock> toolCalls) {
        pending.put(key(userId, sessionId), new Pending(replyId, List.copyOf(toolCalls)));
    }

    public Optional<Pending> get(String userId, String sessionId) {
        return Optional.ofNullable(pending.get(key(userId, sessionId)));
    }

    public void clear(String userId, String sessionId) {
        pending.remove(key(userId, sessionId));
    }

    public boolean hasPending(String userId, String sessionId) {
        return pending.containsKey(key(userId, sessionId));
    }

    /**
     * 从持久化 AgentState 中扫描 ASKING 状态的工具调用，用于重启/刷新后续批。
     *
     * <p>语义必须与框架的 {@code askingToolCalls()} 一致：只看<b>最后一条 assistant 消息</b>。
     * 早期消息里的 ASKING 块可能已经被后续轮次或拒绝结果处理过，扫全历史会复活幻影待审批。
     */
    public static List<ToolUseBlock> findAsking(AgentState state) {
        if (state == null || state.getContext() == null) {
            return List.of();
        }
        Msg lastAssistant = MessageUtils.lastAssistantMessage(state.getContext());
        if (lastAssistant == null || lastAssistant.getContent() == null) {
            return List.of();
        }
        List<ToolUseBlock> asking = new ArrayList<>();
        for (ContentBlock block : lastAssistant.getContent()) {
            if (block instanceof ToolUseBlock tool && tool.getState() == ToolCallState.ASKING) {
                asking.add(tool);
            }
        }
        return List.copyOf(asking);
    }

    private static String key(String userId, String sessionId) {
        return (userId == null ? "" : userId) + "|" + (sessionId == null ? "" : sessionId);
    }
}
