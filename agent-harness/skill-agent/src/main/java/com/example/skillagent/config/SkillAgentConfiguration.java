package com.example.skillagent.config;

import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.ai.AiFactory;
import com.alibaba.nacos.api.ai.AiService;
import com.example.skillagent.skill.RefreshableSkillRepository;
import com.example.skillagent.skill.SkillSeeder;
import com.example.skillagent.skill.SkillWorkspace;
import com.example.skillagent.tools.DemoTools;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.Model;
import io.agentscope.core.nacos.skill.NacosSkillRepository;
import io.agentscope.core.state.JsonFileAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 装配链: AiService(nacos-client, HTTP 传输) → 官方 NacosSkillRepository(经
 * RefreshableSkillRepository 包装) → ReActAgent.skillRepository(...)。
 *
 * <p>agent 构建时框架自动注册 load_skill_through_path 工具并把技能目录注入系统提示词;
 * DynamicSkillMiddleware 每次 call 重新取仓库——所以 refresh 换 delegate 后,
 * <b>下一轮对话就用新技能</b>, 进程不用重启。
 *
 * <p>Nacos 不可达不阻断启动: 工厂返回 null, 包装层空转, agent 无技能照常工作。
 */
@Configuration
@EnableConfigurationProperties(SkillAgentProperties.class)
public class SkillAgentConfiguration {

    private static final Logger log = LoggerFactory.getLogger(SkillAgentConfiguration.class);

    @Bean
    public ObjectMapper skillAgentJsonMapper() {
        return new ObjectMapper();
    }

    @Bean
    public DemoTools demoTools() {
        return new DemoTools();
    }

    @Bean
    public Toolkit skillToolkit(DemoTools demoTools) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(demoTools);
        return toolkit;
    }

    /** 每次调用新建 AiService(官方 repo 不管理其生命周期, 由这里单例持有并统一关闭)。 */
    private AiService newAiService(SkillAgentProperties props) throws Exception {
        Properties p = new Properties();
        p.put(PropertyKeyConst.SERVER_ADDR, props.nacos().serverAddr());
        if (!props.nacos().namespace().isBlank()) {
            p.put(PropertyKeyConst.NAMESPACE, props.nacos().namespace());
        }
        p.put(PropertyKeyConst.USERNAME, props.nacos().username());
        p.put(PropertyKeyConst.PASSWORD, props.nacos().password());
        // skill 下载/订阅走 HTTP 轮询通道(官方示例口径), gRPC 通道不含 ai 模块
        p.put("nacosAiTransportMode", "http");
        return AiFactory.createAiService(p);
    }

    /** AiService 懒加载单例: 创建失败允许下次 refresh 重试, 成功则跨 delegate 复用。 */
    private volatile AiService sharedAiService;

    private AiService aiService(SkillAgentProperties props) {
        AiService cur = sharedAiService;
        if (cur != null) {
            return cur;
        }
        synchronized (this) {
            if (sharedAiService == null) {
                try {
                    sharedAiService = newAiService(props);
                } catch (Exception e) {
                    log.warn("[skills] create AiService failed (will retry on next refresh): {}",
                            e.toString());
                    return null;
                }
            }
            return sharedAiService;
        }
    }

    /** 技能工作区: 缓存树目录 + 框架物化区(runtime, 启动清空)。FS 仓库以 root 为 baseDir。 */
    @Bean
    public SkillWorkspace skillWorkspace(SkillAgentProperties props) {
        try {
            return SkillWorkspace.prepare(Path.of(props.skillWorkDir()));
        } catch (Exception e) {
            throw new IllegalStateException(
                    "创建/清理技能 workspace 失败: " + props.skillWorkDir(), e);
        }
    }

    @Bean
    public RefreshableSkillRepository skillRepository(
            SkillAgentProperties props, SkillWorkspace workspace) {
        // knownSkillNames: 配置名单 ∪ seed 技能(官方扩展无服务端 list API)
        LinkedHashSet<String> names = new LinkedHashSet<>();
        if (props.skillNames() != null) {
            names.addAll(props.skillNames());
        }
        boolean seedEnabled = props.seed() != null && props.seed().enabled();
        if (seedEnabled) {
            names.add(props.seed().skillName());
        }
        List<String> known = new ArrayList<>(names);
        String namespace = props.nacos().namespace() == null ? "" : props.nacos().namespace();
        return new RefreshableSkillRepository(
                () -> {
                    AiService ai = aiService(props);
                    return ai == null
                            ? null
                            : new NacosSkillRepository(ai, namespace, new Properties(), known);
                },
                known,
                workspace);
    }

    @Bean
    public SkillSeeder skillSeeder(SkillAgentProperties props) {
        return new SkillSeeder(props);
    }

    @Bean
    public ReActAgent skillAgent(
            Model model,
            Toolkit skillToolkit,
            RefreshableSkillRepository skillRepository,
            SkillWorkspace workspace,
            SkillAgentProperties props) {
        return ReActAgent.builder()
                .name("skill-agent")
                .sysPrompt(props.sysPrompt())
                .model(model)
                .toolkit(skillToolkit)
                // 注册顺序即优先级(框架: 后注册覆盖同名先注册), 勿调换——
                // 缓存 FS 仓库兜底在前, Nacos 仓库覆盖在后; 物化区固定在 workspace/runtime
                .skillRepository(workspace.repository())
                .skillRepository(skillRepository)
                .skillWorkDir(workspace.runtimeDir())
                .maxIters(props.maxIters())
                .stateStore(new JsonFileAgentStateStore(Path.of(props.stateDir())))
                .build();
    }

    /** 启动序: 先 seed(幂等), 再首刷仓库面板; 全程异步不阻断启动。 */
    @Bean
    public ApplicationRunner skillStartup(SkillAgentProperties props, SkillSeeder seeder,
            RefreshableSkillRepository repository) {
        return args -> {
            if (props.seed() != null && props.seed().enabled()) {
                seeder.publishAsync()
                        .doOnNext(status -> log.info("[seed] {}", status))
                        .subscribe();
            }
            repository.refresh();
        };
    }
}
