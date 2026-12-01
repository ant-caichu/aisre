package com.example.toolsagent.chat;

import com.example.toolsagent.config.PermissionPolicyFactory;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.ConfirmResult;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionRule;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

/** 对话、审批恢复、完整重置。 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private final ReActAgent agent;
    private final ObjectMapper json;
    private final PendingConfirmRegistry pending;
    private final DemoResetService resetService;

    public ChatService(
            ReActAgent agent,
            ObjectMapper json,
            PendingConfirmRegistry pending,
            DemoResetService resetService) {
        this.agent = agent;
        this.json = json;
        this.pending = pending;
        this.resetService = resetService;
    }

    public Flux<ServerSentEvent<String>> stream(
            String userId, String sessionId, String message) {
        if (resolvePending(userId, sessionId).isPresent()) {
            return Flux.error(
                    new ResponseStatusException(
                            HttpStatus.CONFLICT, "存在待审批操作，请先审批或重置"));
        }
        RuntimeContext ctx = context(userId, sessionId);
        PermissionSseMapper mapper = mapper(userId, sessionId);
        return agent.streamEvents(new UserMessage(message), ctx)
                .concatMap(mapper::map)
                .onErrorResume(
                        err -> {
                            log.error("[session={}] agent stream failed", sessionId, err);
                            return Flux.just(mapper.errorEvent(err));
                        });
    }

    public Flux<ServerSentEvent<String>> confirm(
            String userId, String sessionId, boolean approved, String reason, boolean remember) {
        var maybePending = resolvePending(userId, sessionId);
        if (maybePending.isEmpty()) {
            return Flux.error(
                    new ResponseStatusException(HttpStatus.BAD_REQUEST, "当前没有待审批的工具调用"));
        }
        PendingConfirmRegistry.Pending current = maybePending.get();

        PermissionContextState base =
                agent.getAgentState(userId, sessionId).getPermissionContext();
        PermissionContextState updated = base;
        List<ConfirmResult> results = new ArrayList<>();
        String safeReason = reason == null ? "" : reason.trim();

        for (ToolUseBlock call : current.toolCalls()) {
            boolean rememberable =
                    approved && remember && !PermissionPolicyFactory.hasAskRule(base, call.getName());
            List<PermissionRule> rules =
                    rememberable
                            ? List.of(
                                    new PermissionRule(
                                            call.getName(),
                                            null,
                                            PermissionBehavior.ALLOW,
                                            "user"))
                            : List.of();
            if (rememberable) {
                updated = PermissionPolicyFactory.withAllowRule(updated, call.getName(), "user");
            }
            results.add(
                    safeReason.isEmpty()
                            ? new ConfirmResult(approved, call, rules)
                            : new ConfirmResult(approved, call, rules, safeReason));
        }

        if (updated != base) {
            agent.replacePermissionContext(userId, sessionId, updated);
        }

        Map<String, Object> metadata = new HashMap<>();
        metadata.put(Msg.METADATA_CONFIRM_RESULTS, results);
        Msg resume =
                Msg.builder()
                        .name("user")
                        .role(MsgRole.USER)
                        .textContent(approved ? "approved" : "denied")
                        .metadata(metadata)
                        .build();

        // 不在恢复前清 pending：等 mapper 看到 USER_CONFIRM_RESULT（框架已接受审批）再清，
        // 这样恢复流失败/客户端断开时仍可重试。
        log.info(
                "[session={}] confirm approved={} tools={} remember={}",
                sessionId,
                approved,
                current.toolCalls().stream().map(ToolUseBlock::getName).toList(),
                remember);

        RuntimeContext ctx = context(userId, sessionId);
        PermissionSseMapper mapper = mapper(userId, sessionId);
        return agent.streamEvents(List.of(resume), ctx)
                .concatMap(mapper::map)
                .onErrorResume(
                        err -> {
                            log.error("[session={}] confirm resume failed", sessionId, err);
                            return Flux.just(mapper.errorEvent(err));
                        });
    }

    public Map<String, Object> reset(String userId, String sessionId) {
        return resetService.reset(userId, sessionId);
    }

    /**
     * 待审批工具来源：优先本进程缓存；缓存为空（进程重启/页面刷新后的新实例）时回退到
     * AgentState 最后一条 assistant 消息里的 ASKING 调用，与框架的恢复语义一致。
     */
    private java.util.Optional<PendingConfirmRegistry.Pending> resolvePending(
            String userId, String sessionId) {
        var cached = pending.get(userId, sessionId);
        if (cached.isPresent()) {
            return cached;
        }
        List<ToolUseBlock> asking =
                PendingConfirmRegistry.findAsking(agent.getAgentState(userId, sessionId));
        return asking.isEmpty()
                ? java.util.Optional.empty()
                : java.util.Optional.of(new PendingConfirmRegistry.Pending(null, asking));
    }

    private RuntimeContext context(String userId, String sessionId) {
        return RuntimeContext.builder().userId(userId).sessionId(sessionId).build();
    }

    private PermissionSseMapper mapper(String userId, String sessionId) {
        return new PermissionSseMapper(userId, sessionId, json, pending);
    }
}
