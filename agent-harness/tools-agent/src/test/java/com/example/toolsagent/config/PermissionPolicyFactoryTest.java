package com.example.toolsagent.config;

import static org.junit.jupiter.api.Assertions.*;

import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import java.util.List;
import org.junit.jupiter.api.Test;

class PermissionPolicyFactoryTest {

    private static final ToolsAgentProperties.Permission PERMISSION =
            new ToolsAgentProperties.Permission(
                    "DEFAULT",
                    List.of("delete_order"),
                    List.of("get_customer_profile"),
                    List.of("export_orders"));

    @Test
    void buildsModeAndRuleTables() {
        PermissionContextState ctx = PermissionPolicyFactory.create(PERMISSION);

        assertEquals(PermissionMode.DEFAULT, ctx.getMode());
        assertEquals(
                PermissionBehavior.DENY, ctx.getDenyRules().get("delete_order").get(0).behavior());
        assertEquals(
                PermissionBehavior.ASK,
                ctx.getAskRules().get("get_customer_profile").get(0).behavior());
        assertEquals(
                PermissionBehavior.ALLOW,
                ctx.getAllowRules().get("export_orders").get(0).behavior());
        assertNull(ctx.getDenyRules().get("delete_order").get(0).ruleContent());
        assertEquals(
                PermissionPolicyFactory.RULE_SOURCE,
                ctx.getDenyRules().get("delete_order").get(0).source());
    }

    @Test
    void detectsAskRuleByToolName() {
        PermissionContextState ctx = PermissionPolicyFactory.create(PERMISSION);
        assertTrue(PermissionPolicyFactory.hasAskRule(ctx, "get_customer_profile"));
        assertFalse(PermissionPolicyFactory.hasAskRule(ctx, "refund_order"));
    }

    @Test
    void withAllowRulePreservesModeAndExistingRules() {
        PermissionContextState base =
                PermissionPolicyFactory.create(
                        new ToolsAgentProperties.Permission(
                                "explore",
                                List.of("delete_order"),
                                List.of("get_customer_profile"),
                                List.of()));
        PermissionContextState updated =
                PermissionPolicyFactory.withAllowRule(base, "refund_order", "user");

        assertEquals(PermissionMode.EXPLORE, updated.getMode());
        assertTrue(updated.getDenyRules().containsKey("delete_order"));
        assertTrue(updated.getAskRules().containsKey("get_customer_profile"));
        assertEquals(
                PermissionBehavior.ALLOW,
                updated.getAllowRules().get("refund_order").get(0).behavior());
    }
}
