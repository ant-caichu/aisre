package com.example.toolsagent.policy;

import com.example.toolsagent.chat.PendingConfirmRegistry;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionDecision;
import io.agentscope.core.permission.PermissionEngine;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.Toolkit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** 权限目录 / 判定 / 模式切换：全部直接使用框架 {@link PermissionEngine}。 */
@Service
public class PolicyService {

    private final ReActAgent agent;
    private final Toolkit toolkit;
    private final PendingConfirmRegistry pending;

    public PolicyService(ReActAgent agent, Toolkit toolkit, PendingConfirmRegistry pending) {
        this.agent = agent;
        this.toolkit = toolkit;
        this.pending = pending;
    }

    public Map<String, Object> snapshot(String userId, String sessionId) {
        AgentState state = agent.getAgentState(userId, sessionId);
        PermissionContextState context = state.getPermissionContext();

        Map<String, Object> rules = new LinkedHashMap<>();
        rules.put("allow", rulesView(context.getAllowRules()));
        rules.put("deny", rulesView(context.getDenyRules()));
        rules.put("ask", rulesView(context.getAskRules()));

        List<Map<String, Object>> tools =
                toolkit.getToolNames().stream()
                        .sorted()
                        .map(name -> toolView(name, context))
                        .toList();

        var cached = pending.get(userId, sessionId);
        List<ToolUseBlock> pendingCalls =
                cached.map(PendingConfirmRegistry.Pending::toolCalls)
                        .orElseGet(() -> PendingConfirmRegistry.findAsking(state));
        List<Map<String, Object>> pendingViews =
                pendingCalls.stream()
                        .map(
                                call -> {
                                    Map<String, Object> view = new LinkedHashMap<>();
                                    view.put("id", call.getId());
                                    view.put("name", call.getName());
                                    view.put("input", call.getInput());
                                    return view;
                                })
                        .toList();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", context.getMode().name());
        out.put("rules", rules);
        out.put("tools", tools);
        out.put("pendingConfirm", pendingViews.size());
        out.put("pendingToolCalls", pendingViews);
        out.put("pendingReplyId", cached.map(PendingConfirmRegistry.Pending::replyId).orElse(null));
        return out;
    }

    public Map<String, Object> check(
            String userId, String sessionId, String toolName, Map<String, Object> input) {
        AgentTool agentTool = toolkit.getTool(toolName);
        if (!(agentTool instanceof ToolBase tool)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "unknown tool: " + toolName);
        }
        Map<String, Object> safeInput = input == null ? Map.of() : input;
        PermissionDecision decision =
                new PermissionEngine(agent.getAgentState(userId, sessionId).getPermissionContext())
                        .checkPermission(tool, safeInput)
                        .block();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tool", toolName);
        out.put("readOnly", tool.isReadOnly());
        out.put("behavior", decision.getBehavior().name());
        out.put("message", decision.getMessage());
        out.put("decisionReason", decision.getDecisionReason());
        return out;
    }

    public String switchMode(String userId, String sessionId, String mode) {
        if (pending.hasPending(userId, sessionId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "存在待审批操作，先审批或重置后再切换模式");
        }
        PermissionMode target = PermissionMode.fromString(mode);
        agent.setPermissionMode(userId, sessionId, target);
        return target.name();
    }

    private Map<String, Object> toolView(String name, PermissionContextState context) {
        AgentTool tool = toolkit.getTool(name);
        PermissionDecision decision =
                new PermissionEngine(context)
                        .checkPermission((ToolBase) tool, Map.of())
                        .block();

        Map<String, Object> view = new LinkedHashMap<>();
        view.put("name", name);
        view.put("description", tool.getDescription());
        view.put("readOnly", tool.isReadOnly());
        view.put("behavior", decision.getBehavior().name());
        view.put("reason", decision.getDecisionReason());
        return view;
    }

    private Map<String, Object> rulesView(Map<String, List<PermissionRule>> table) {
        Map<String, Object> out = new LinkedHashMap<>();
        table.forEach(
                (tool, rules) ->
                        out.put(
                                tool,
                                rules.stream()
                                        .map(
                                                r -> {
                                                    Map<String, Object> view = new LinkedHashMap<>();
                                                    view.put("behavior", r.behavior().name());
                                                    view.put("ruleContent", r.ruleContent());
                                                    view.put("source", r.source());
                                                    return view;
                                                })
                                        .toList()));
        return out;
    }
}
