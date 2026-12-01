package com.example.toolsagent.config;

import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.permission.PermissionRule;
import java.util.List;

/**
 * 把 yml 中的工具名列表翻译成 AgentScope 的 {@link PermissionContextState}。
 *
 * <p>规则只做工具名级匹配（{@code ruleContent = null}），因为 {@code ToolBase.matchRule}
 * 的默认实现只接受 null；MCP 工具没有覆写参数级匹配。
 */
public final class PermissionPolicyFactory {

    public static final String RULE_SOURCE = "tools-agent.application.yml";

    private PermissionPolicyFactory() {}

    public static PermissionContextState create(ToolsAgentProperties.Permission permission) {
        PermissionContextState.Builder builder =
                PermissionContextState.builder().mode(PermissionMode.fromString(permission.mode()));

        for (String tool : safe(permission.denyTools())) {
            builder.addDenyRule(tool, rule(tool, PermissionBehavior.DENY));
        }
        for (String tool : safe(permission.askTools())) {
            builder.addAskRule(tool, rule(tool, PermissionBehavior.ASK));
        }
        for (String tool : safe(permission.allowTools())) {
            builder.addAllowRule(tool, rule(tool, PermissionBehavior.ALLOW));
        }
        return builder.build();
    }

    /** 复制一份上下文并追加一条工具名级 ALLOW 规则，用于用户点「记住」后持久化。 */
    public static PermissionContextState withAllowRule(
            PermissionContextState context, String toolName, String source) {
        PermissionContextState.Builder builder =
                PermissionContextState.builder().mode(context.getMode());
        context.getWorkingDirectories().forEach(builder::addWorkingDirectory);
        copyRules(context, builder);
        builder.addAllowRule(toolName, new PermissionRule(toolName, null, PermissionBehavior.ALLOW, source));
        return builder.build();
    }

    public static boolean hasAskRule(PermissionContextState context, String toolName) {
        return context.getAskRules().containsKey(toolName);
    }

    private static PermissionRule rule(String toolName, PermissionBehavior behavior) {
        return new PermissionRule(toolName, null, behavior, RULE_SOURCE);
    }

    private static void copyRules(
            PermissionContextState context, PermissionContextState.Builder builder) {
        context.getAllowRules()
                .forEach((tool, rules) -> rules.forEach(r -> builder.addAllowRule(tool, r)));
        context.getDenyRules()
                .forEach((tool, rules) -> rules.forEach(r -> builder.addDenyRule(tool, r)));
        context.getAskRules()
                .forEach((tool, rules) -> rules.forEach(r -> builder.addAskRule(tool, r)));
    }

    private static List<String> safe(List<String> values) {
        return values == null ? List.of() : values;
    }
}
