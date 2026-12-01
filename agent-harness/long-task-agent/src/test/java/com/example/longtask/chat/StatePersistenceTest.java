package com.example.longtask.chat;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.message.UserMessage;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.JsonFileAgentStateStore;
import io.agentscope.core.state.PlanModeContextState;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 证明框架的恢复底座：同一个状态目录、新进程/新实例，能从 (userId, sessionId) 槽位
 * 读回对话、压缩摘要和 Plan Mode 状态。这是"重启后续跑"的前提。
 */
class StatePersistenceTest {

    @TempDir Path stateDir;

    @Test
    void restoresConversationSummaryAndPlanModeAcrossStoreInstances() {
        PlanModeContextState plan = new PlanModeContextState();
        plan.setPlanActive(true);
        plan.setCurrentPlanFile("plans/PLAN.md");

        AgentState state =
                AgentState.builder()
                        .sessionId("s1")
                        .userId("alice")
                        .summary("已完成 clean，下一步 metrics")
                        .addMessage(new UserMessage("分析 sales-2026-q3 并生成季度报告"))
                        .planModeContext(plan)
                        .build();

        // 模拟进程 A 结束时落盘
        new JsonFileAgentStateStore(stateDir).save("alice", "s1", "agent_state", state);

        // 模拟进程 B / 重启后加载
        AgentState restored =
                new JsonFileAgentStateStore(stateDir)
                        .get("alice", "s1", "agent_state", AgentState.class)
                        .orElseThrow();

        assertThat(restored.getSessionId()).isEqualTo("s1");
        assertThat(restored.getSummary()).isEqualTo("已完成 clean，下一步 metrics");
        assertThat(restored.getContext()).hasSize(1);
        assertThat(restored.getPlanModeContext().isPlanActive()).isTrue();
        assertThat(restored.getPlanModeContext().getCurrentPlanFile()).isEqualTo("plans/PLAN.md");
    }
}
