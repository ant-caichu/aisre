package com.example.longtask.chat;

import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolCallState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.state.AgentState;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 当前进程内的待审批工具调用缓存。
 *
 * <p>为什么需要它：框架的 {@code RequireUserConfirmEvent} 只带 ToolUseBlock 的快照，
 * 而恢复调用需要把<b>同一个</b> ToolUseBlock 包进 {@code ConfirmResult}。事件流结束后，
 * 应用侧必须自己保存这些对象，直到用户点"批准/拒绝"。
 *
 * <p>跨进程兜底：框架在发布审批事件前会把 pending 工具状态写进 AgentState。重启后内存
 * 缓存为空时，{@link #findAsking(AgentState)} 从持久化的对话上下文里找回
 * {@link ToolCallState#ASKING} 的工具调用，继续完成审批。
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

    /**
     * 从持久化的 AgentState 中扫描处于 ASKING 状态的工具调用。用于进程重启后的审批兜底。
     */
    public static List<ToolUseBlock> findAsking(AgentState state) {
        if (state == null || state.getContext() == null) {
            return List.of();
        }
        List<ToolUseBlock> asking = new ArrayList<>();
        for (Msg msg : state.getContext()) {
            if (msg.getContent() == null) {
                continue;
            }
            for (ContentBlock block : msg.getContent()) {
                if (block instanceof ToolUseBlock tool
                        && tool.getState() == ToolCallState.ASKING) {
                    asking.add(tool);
                }
            }
        }
        return List.copyOf(asking);
    }

    private static String key(String userId, String sessionId) {
        return (userId == null ? "" : userId) + "|" + (sessionId == null ? "" : sessionId);
    }
}
