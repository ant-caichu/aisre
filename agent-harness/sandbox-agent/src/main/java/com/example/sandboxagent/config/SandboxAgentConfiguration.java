package com.example.sandboxagent.config;

import com.example.sandboxagent.sandbox.SandboxEventBus;
import com.example.sandboxagent.sandbox.opensandbox.OpenSandboxClientOptions;
import com.example.sandboxagent.sandbox.opensandbox.OpenSandboxFilesystemSpec;
import io.agentscope.core.model.Model;
import io.agentscope.core.state.JsonFileAgentStateStore;
import io.agentscope.core.tracing.OtelTracingMiddleware;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.filesystem.spec.LocalFilesystemSpec;
import io.agentscope.harness.agent.sandbox.snapshot.LocalSnapshotSpec;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Code Agent 装配：同一个 HarnessAgent 骨架，两种执行后端。
 *
 * <ul>
 *   <li>{@code backend=opensandbox}（默认）：文件工具与 shell 工具全部经
 *       {@link OpenSandboxFilesystemSpec} 落到远端容器；</li>
 *   <li>{@code backend=local}：显式对照模式，{@code LocalFilesystemSpec} 让 shell 跑在宿主机。
 *       仅用于演示“没有隔离会怎样”，不要对公网开放。</li>
 * </ul>
 *
 * <p>HarnessAgent 的沙箱生命周期是“每次 call 一个沙箱”：start 建/连容器并恢复快照，
 * 工具执行，stop 打快照，shutdown 销毁容器。状态通过 AgentStateStore 的
 * (userId, sessionId) 槽位持久化，所以同一 sessionId 的下一轮仍能看到上一轮写的代码。
 */
@Configuration
@EnableConfigurationProperties({SandboxAgentProperties.class, SandboxOtelProperties.class})
public class SandboxAgentConfiguration {

    private static final Logger log = LoggerFactory.getLogger(SandboxAgentConfiguration.class);

    private static final String DEFAULT_SYS_PROMPT =
            """
            你是运行在远端沙箱里的 Code Agent。你的 read_file/write_file/edit_file/glob/grep/
            shell 工具全部在 OpenSandbox 容器内执行，工作区是 /workspace。

            工作规则：
            1. 接到编码任务，先把方案想清楚，再写文件。优先用 write_file / edit_file 落代码，
               用 execute 运行编译器、解释器或测试。
            2. 任何“完成”的结论都必须有实际执行结果支撑：贴出关键命令、退出码和输出。
               不要只生成代码就宣称成功。
            3. 命令失败时读 stderr，定位原因后修正并重试；同一错误不要重复三次以上。
            4. 沙箱默认没有外网保证，不要依赖 pip install / npm install 能成功；优先用镜像里
               已有的 python3、bash。写 Python 时用 python3 运行验证。
            5. 回答用中文，简要列出：写了哪些文件、执行了什么命令、验证结果是什么。
            6. 不要尝试访问宿主机路径（/Users、/etc 等）；沙箱边界就是你的工作边界。
            """;

    private static final String AGENTS_MD =
            """
            # 沙箱 Code Agent 工作区

            本目录（容器内 /workspace）是 agent 的唯一可写工作区。
            宿主机同名目录只提供只读投影（AGENTS.md），不会把容器内产物自动同步回来。

            ## 约定

            - Python 脚本放 `src/`，运行验证用 `python3 src/xxx.py`；
            - 需要多文件时先建目录，再写文件；
            - 每次改完代码都实际运行一次，把退出码和输出作为完成依据；
            - 临时文件放 `/tmp`，不要污染工作区。
            """;

    @Bean
    public com.fasterxml.jackson.databind.ObjectMapper sandboxJsonMapper() {
        // SSE 用 fasterxml Jackson 2；Boot 4 自动装配的是 Jackson 3(tools.jackson)
        return new com.fasterxml.jackson.databind.ObjectMapper();
    }

    @Bean(destroyMethod = "close")
    public HarnessAgent sandboxAgent(
            Model model,
            SandboxAgentProperties props,
            SandboxOtelProperties otelProps,
            SandboxEventBus eventBus) {
        // HarnessAgent.build() 会校验 workspace 目录；先建好目录与 AGENTS.md，避免启动期 WARN
        try {
            ensureWorkspace(props);
        } catch (IOException e) {
            throw new UncheckedIOException("初始化 sandbox-agent workspace 失败", e);
        }

        String sysPrompt =
                props.sysPrompt() == null || props.sysPrompt().isBlank()
                        ? DEFAULT_SYS_PROMPT
                        : props.sysPrompt();

        HarnessAgent.Builder builder =
                HarnessAgent.builder()
                        .name("sandbox-code-agent")
                        .description("在 OpenSandbox 容器里写代码、跑命令、验证结果的 Code Agent")
                        .sysPrompt(sysPrompt)
                        .model(model)
                        .workspace(Path.of(props.workspaceDir()))
                        .stateStore(new JsonFileAgentStateStore(Path.of(props.stateDir())))
                        .maxIters(props.maxInters())
                        .maxRetries(props.maxRetries())
                        // 沙箱内的 code agent 不需要联网工具；减少绕过工作区隔离的入口
                        .disableWebTools()
                        .enablePendingToolRecovery(true);
        attachTracing(builder, otelProps.enabled());

        if (props.opensandboxBackend()) {
            OpenSandboxClientOptions options =
                    new OpenSandboxClientOptions(
                            props.opensandboxDomain(),
                            props.opensandboxProtocol(),
                            props.opensandboxApiKey(),
                            props.opensandboxImage(),
                            props.opensandboxWorkspaceRoot(),
                            props.opensandboxTimeoutSeconds(),
                            props.requestTimeoutSeconds(),
                            props.opensandboxCpu(),
                            props.opensandboxMemory());
            options.setTracingEnabled(props.opensandboxTracingEnabled());
            OpenSandboxFilesystemSpec spec =
                    new OpenSandboxFilesystemSpec(
                            options, new LocalSnapshotSpec(props.snapshotDir()), eventBus);
            // 只把 AGENTS.md 投影进沙箱；skills/subagents 等不参与本 demo
            spec.workspaceProjectionRoots(List.of("AGENTS.md"));
            spec.isolationScope(IsolationScope.SESSION);
            builder.filesystem(spec);
            log.info(
                    "[sandbox-agent] backend=opensandbox domain={} image={} workspaceRoot={}",
                    props.opensandboxDomain(),
                    props.opensandboxImage(),
                    props.opensandboxWorkspaceRoot());
        } else {
            LocalFilesystemSpec local =
                    new LocalFilesystemSpec()
                            .project(Path.of(props.workspaceDir()))
                            .executeTimeoutSeconds(60)
                            .isolationScope(IsolationScope.SESSION);
            builder.filesystem(local);
            log.warn(
                    "[sandbox-agent] backend=local: shell 直接跑在宿主机, 没有隔离, 仅用于对照演示");
        }
        return builder.build();
    }

    /**
     * 初始化宿主机 side 的目录与 AGENTS.md。
     *
     * <p>AGENTS.md 通过 WorkspaceProjection 在沙箱 start 时写入 /workspace/AGENTS.md；
     * 它本身不包含宿主机路径，避免把部署细节带进模型上下文。
     */
    @Bean
    public ApplicationRunner sandboxWorkspaceInitializer(SandboxAgentProperties props) {
        return args -> {
            try {
                ensureWorkspace(props);
                log.info(
                        "[workspace] ready at {} (state={}, snapshots={})",
                        Path.of(props.workspaceDir()).toAbsolutePath(),
                        Path.of(props.stateDir()).toAbsolutePath(),
                        Path.of(props.snapshotDir()).toAbsolutePath());
            } catch (IOException e) {
                throw new UncheckedIOException(
                        "初始化 sandbox-agent workspace 失败: " + props.workspaceDir(), e);
            }
        };
    }

    /**
     * 挂载 AgentScope 的 OTel tracing middleware。
     *
     * <p>必须在 {@code HarnessAgent.build()} 之前调用：middleware 构造器会注册 Reactor 的
     * ContextPropagationOperator，保证异步链路里的 span 父子关系。
     */
    static HarnessAgent.Builder attachTracing(HarnessAgent.Builder builder, boolean enabled) {
        if (!enabled) {
            return builder;
        }
        return builder.middleware(new OtelTracingMiddleware());
    }

    private static void ensureWorkspace(SandboxAgentProperties props) throws IOException {
        Path workspace = Path.of(props.workspaceDir());
        Files.createDirectories(workspace);
        Files.createDirectories(Path.of(props.stateDir()));
        Files.createDirectories(Path.of(props.snapshotDir()));
        Path agents = workspace.resolve("AGENTS.md");
        if (Files.notExists(agents)) {
            Files.writeString(agents, AGENTS_MD, StandardCharsets.UTF_8);
        }
    }
}
