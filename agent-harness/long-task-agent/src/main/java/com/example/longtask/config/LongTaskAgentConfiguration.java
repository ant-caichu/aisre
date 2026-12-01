package com.example.longtask.config;

import com.example.longtask.middleware.LongTaskBudgetMiddleware;
import com.example.longtask.tools.LongTaskTools;
import com.example.longtask.tools.PublishReportTool;
import io.agentscope.core.model.Model;
import io.agentscope.core.state.JsonFileAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tracing.OtelTracingMiddleware;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.MemoryConfig;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;
import io.agentscope.harness.agent.memory.compaction.ToolResultEvictionConfig;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 长任务示例的 HarnessAgent 装配。
 *
 * <p>对照调研结论，这里把"长耗时任务质量"拆成可配置的几层：
 * <ul>
 *   <li>可恢复：{@code JsonFileAgentStateStore} 按 (userId, sessionId) 落盘 AgentState；</li>
 *   <li>上下文：compaction（按消息数）+ 超大工具结果落盘 + 两层长期记忆；</li>
 *   <li>正确性：Plan Mode（只读规划 + plan_exit 人工审批）+ 敏感工具 ToolBase ASK；</li>
 *   <li>护栏：maxInters / maxRetries / 模型调用预算 middleware；</li>
 *   <li>观测：OtelTracingMiddleware + 控制台 span 摘要。</li>
 * </ul>
 *
 * <p>刻意<b>不</b>设置 {@code permissionContext} 规则：一旦有规则，完整权限引擎会启用，
 * DEFAULT 模式下只读工具也会 ASK。把审批收敛到 {@link PublishReportTool#checkPermissions}
 * 与 Plan Mode 自带的 {@code plan_exit}，演示更聚焦。
 */
@Configuration
@EnableConfigurationProperties(LongTaskAgentProperties.class)
public class LongTaskAgentConfiguration {

    private static final Logger log = LoggerFactory.getLogger(LongTaskAgentConfiguration.class);

    private static final String AGENTS_MD =
            """
            # 长任务数据分析师

            你负责把数据集加工成季度分析报告。工作区里的 artifacts/ 是你的 checkpoint 目录，
            reports/ 是最终报告目录。

            ## 工作规则

            1. 接到多阶段任务时先进入 Plan Mode：只用只读工具调研，把计划写到 plans/PLAN.md，
               然后调用 plan_exit 请求人工批准。批准前不要执行任何写操作。
            2. 执行阶段按 clean → metrics → insights → draft 的顺序调用 run_analysis_stage。
               每次先调用 check_progress；已完成阶段会被工具幂等跳过，不要重复执行。
            3. 发布报告必须调用 publish_report；该工具会触发人工确认。
            4. 汇报要说清楚：已完成哪些阶段、checkpoint 在哪、下一步是什么。
            5. 不要编造数据；工具输出为准。

            ## 阶段目录

            - clean: 数据清洗
            - metrics: 指标计算
            - insights: 洞察生成
            - draft: 报告起草
            """;

    @Bean
    public LongTaskTools longTaskTools(LongTaskAgentProperties props) {
        return new LongTaskTools(Path.of(props.workspaceDir()), props.stageDelaySeconds());
    }

    /**
     * 业务工具注册点。Toolkit.copy 在 build 时只复制注册表结构，工具实例按引用共享，
     * 因此工具类必须无状态（本示例的 checkpoint 状态在磁盘上，符合要求）。
     */
    @Bean
    public Toolkit longTaskToolkit(LongTaskTools tools) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(tools);
        // 敏感工具单独用 ToolBase 包装，才能在 checkPermissions 返回 ASK
        toolkit.registerTool(new PublishReportTool(tools));
        return toolkit;
    }

    /** SSE 事件序列化用 fasterxml Jackson 2；Boot 4 自动装配的是 Jackson 3。 */
    @Bean
    public com.fasterxml.jackson.databind.ObjectMapper longTaskJsonMapper() {
        return new com.fasterxml.jackson.databind.ObjectMapper();
    }

    @Bean(destroyMethod = "close")
    public HarnessAgent longTaskAgent(
            Model model, Toolkit toolkit, LongTaskAgentProperties props) {
        HarnessAgent.Builder builder =
                HarnessAgent.builder()
                        .name("long-task-agent")
                        .description("演示长耗时任务质量保障的 HarnessAgent")
                        .sysPrompt(props.sysPrompt())
                        // DashScopeChatModel bean 由 agentscope-dashscope-spring-boot-starter 装配
                        .model(model)
                        .toolkit(toolkit)
                        .workspace(Path.of(props.workspaceDir()))
                        // 显式指到 ./data/state，避免默认落到 ~/.agentscope/state
                        .stateStore(new JsonFileAgentStateStore(Path.of(props.stateDir())))
                        // 上下文深度：16 条消息就压缩，保留最近 4 条；演示阈值故意调低
                        .compaction(
                                CompactionConfig.builder()
                                        .triggerMessages(props.compactionTriggerMessages())
                                        .keepMessages(props.compactionKeepMessages())
                                        .flushBeforeCompact(true)
                                        .build())
                        // 上下文宽度：单条工具结果超过 6K 字符就落盘，留 read_file 指针
                        .toolResultEviction(
                                ToolResultEvictionConfig.builder()
                                        .maxResultChars(props.evictionMaxChars())
                                        .previewChars(800)
                                        .build())
                        // 两层长期记忆：memory/YYYY-MM-DD.md -> MEMORY.md，每轮注入 system prompt
                        .memory(MemoryConfig.defaults())
                        // Plan Mode: plan_enter / plan_write / plan_exit + 只读工具约束
                        .enablePlanMode()
                        .planFileDirectory(props.planDir())
                        // todo_write 待办清单，随 AgentState 持久化
                        .enableTaskList()
                        // 只保留文件/记忆/Plan 工具，关闭 shell 与 web，降低只读绕过面
                        .disableShellTool()
                        .disableWebTools()
                        .maxIters(props.maxInters())
                        .maxRetries(props.maxRetries())
                        // 中断后恢复悬挂的工具调用（reasoning 结束但工具未执行）
                        .enablePendingToolRecovery(true)
                        .middleware(new LongTaskBudgetMiddleware(props.modelCallBudget()));

        if (props.otelEnabled()) {
            // 需要 GlobalOpenTelemetry 已注册（见 OpenTelemetryConfiguration）
            builder.middleware(new OtelTracingMiddleware());
        }
        return builder.build();
    }

    /**
     * 启动时准备 workspace。Harness 把 AGENTS.md / MEMORY.md / plans / artifacts 都放在
     * workspace 下；状态目录与 workspace 分离，便于模拟"workspace 被清空后仍能恢复上下文"。
     */
    @Bean
    public ApplicationRunner longTaskWorkspaceInitializer(LongTaskAgentProperties props) {
        return args -> {
            Path workspace = Path.of(props.workspaceDir());
            try {
                Files.createDirectories(workspace.resolve(props.planDir()));
                Files.createDirectories(workspace.resolve("artifacts"));
                Files.createDirectories(workspace.resolve("reports"));
                Path agents = workspace.resolve("AGENTS.md");
                if (Files.notExists(agents)) {
                    Files.createDirectories(workspace);
                    Files.writeString(agents, AGENTS_MD, StandardCharsets.UTF_8);
                    log.info("[workspace] wrote {}", agents.toAbsolutePath());
                }
                log.info(
                        "[workspace] ready at {} (state at {})",
                        workspace.toAbsolutePath(),
                        Path.of(props.stateDir()).toAbsolutePath());
            } catch (IOException e) {
                throw new UncheckedIOException("初始化 workspace 失败: " + workspace, e);
            }
        };
    }
}
