package com.example.skillagent.skill;

import io.agentscope.core.nacos.skill.NacosSkillRepository;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import io.agentscope.core.skill.repository.AgentSkillRepositoryInfo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 官方 NacosSkillRepository 的可刷新包装。
 *
 * <p>为什么包一层(官方调研实测结论):
 * <ul>
 *   <li><b>热更</b>: 官方 repo 内部按内容签名缓存, 已加载技能不会自动热替换——
 *       重建 delegate 实例即可强制全量重拉。agentscope 的 DynamicSkillMiddleware
 *       每次 call 都从这里取仓库, 因此"控制台改技能 → POST refresh → 下一轮对话生效"。
 *   <li><b>可观测</b>: 逐技能加载的异常在这里收集, 管理面板能看到"哪个技能为什么没下来"。
 *   <li><b>可达性降级 + 本地缓存</b>: AiService 创建失败时 delegate 为 null, 所有方法安全空转;
 *       技能由注册在其后的 {@link SkillWorkspace} 缓存仓库兜底(注册顺序即优先级, 见
 *       SkillAgentConfiguration), Nacos3 挂了不影响启动与技能可用。
 * </ul>
 *
 * <p>缓存三条纪律(Nacos 唯一事实源, workspace 只是缓存, 不人工干预):
 * <ol>
 *   <li>refresh 拉到 → 回写缓存树; Nacos 明确"不存在/无在线版本" → 删缓存 + 剪掉名单外目录;
 *   <li>单技能瞬时错误(超时/5xx) → 保留旧缓存继续服务(stale-while-error);
 *   <li>Nacos 整体不可达 → 本轮回写/删除/剪枝全部跳过, 防止网络抖动洗掉缓存。
 * </ol>
 *
 * <p>save/delete 恒 false(官方只读, 空操作打 warn)——写路径在 SkillSeeder 走 admin API,
 * 缓存回写只发生在 refresh() 内部、面向 workspace 的 FS 仓库。
 */
public class RefreshableSkillRepository implements AgentSkillRepository {

    private static final Logger log = LoggerFactory.getLogger(RefreshableSkillRepository.class);

    private final Supplier<NacosSkillRepository> factory;
    private final List<String> knownSkillNames;
    /** 技能工作区(缓存回写/清理的目标); 为 null 时缓存同步整体关闭。 */
    private final SkillWorkspace workspace;

    private volatile NacosSkillRepository delegate;
    private volatile Map<String, String> lastErrors = Map.of();
    private volatile long refreshedAt;
    private volatile int refreshCount;

    public RefreshableSkillRepository(
            Supplier<NacosSkillRepository> factory,
            List<String> knownSkillNames,
            SkillWorkspace workspace) {
        this.factory = factory;
        this.knownSkillNames = List.copyOf(knownSkillNames);
        this.workspace = workspace;
    }

    public synchronized void refresh() {
        NacosSkillRepository fresh;
        try {
            fresh = factory.get();
        } catch (Exception e) {
            log.warn("[skills] Nacos client unavailable: {}", e.toString());
            fresh = null;
        }
        Map<String, String> errors = new LinkedHashMap<>();
        if (fresh != null) {
            for (String name : knownSkillNames) {
                try {
                    AgentSkill skill = fresh.getSkill(name);
                    if (skill == null) {
                        errors.put(name, "not found / no online version");
                        dropFromCache(name);
                    } else {
                        writeToCache(name, skill, errors);
                    }
                } catch (IllegalArgumentException e) {
                    // 官方实现把 NacosException NOT_FOUND 转译为 IAE: 明确不存在 → 删缓存
                    errors.put(name, "not found / no online version");
                    dropFromCache(name);
                } catch (Exception e) {
                    // 瞬时错误: 保留旧缓存继续服务(stale-while-error)
                    errors.put(name, e.getClass().getSimpleName() + ": " + rootMessage(e));
                }
            }
            pruneUnknownFromCache();
        } else {
            // Nacos 整体不可达: 不回写、不删除、不剪枝, 缓存是唯一的技能来源
            errors.put("__nacos__", "ai service unavailable");
        }
        NacosSkillRepository old = this.delegate;
        this.delegate = fresh;
        this.lastErrors = Map.copyOf(errors);
        this.refreshedAt = System.currentTimeMillis();
        this.refreshCount++;
        if (old != null && old != fresh) {
            try {
                old.close();
            } catch (Exception ignored) {
            }
        }
        log.info(
                "[skills] refresh #{}: {} names known, {} errors",
                refreshCount,
                knownSkillNames.size(),
                errors.size());
    }

    private NacosSkillRepository require() {
        NacosSkillRepository d = delegate;
        if (d == null) {
            refresh();
            d = delegate;
        }
        return d;
    }

    // ---------- 缓存同步(Nacos 唯一事实源) ----------

    /** 成功拉取 → 回写缓存树(标准 SKILL.md + 资源布局, 由框架 save 序列化)。 */
    private void writeToCache(String name, AgentSkill skill, Map<String, String> errors) {
        if (workspace == null) {
            return;
        }
        try {
            if (!workspace.repository().save(List.of(skill), true)) {
                errors.put(name, "cache sync failed: repository.save returned false");
            }
        } catch (Exception e) {
            errors.put(name, "cache sync failed: " + rootMessage(e));
        }
    }

    /** 明确不存在 → 删缓存; 目录本就不存在时框架返回 false, 忽略即可。 */
    private void dropFromCache(String name) {
        if (workspace == null) {
            return;
        }
        try {
            workspace.repository().delete(name);
        } catch (Exception e) {
            log.warn("[skills] cache delete of '{}' failed: {}", name, e.toString());
        }
    }

    /** 仅在本轮 delegate 可达时调用: 清理不在已知名单内的缓存技能目录。 */
    private void pruneUnknownFromCache() {
        if (workspace == null) {
            return;
        }
        try (Stream<Path> dirs = Files.list(workspace.root())) {
            dirs.filter(Files::isDirectory)
                    .filter(d -> Files.exists(d.resolve("SKILL.md")))
                    .map(d -> d.getFileName().toString())
                    .filter(n -> !knownSkillNames.contains(n))
                    .forEach(this::dropFromCache);
        } catch (IOException e) {
            log.warn("[skills] cache prune failed: {}", e.toString());
        }
    }

    // ---------- SPI 委托 ----------

    @Override
    public AgentSkill getSkill(String name) {
        NacosSkillRepository d = require();
        return d == null ? null : d.getSkill(name);
    }

    @Override
    public List<String> getAllSkillNames() {
        NacosSkillRepository d = require();
        return d == null ? List.of() : d.getAllSkillNames();
    }

    @Override
    public List<AgentSkill> getAllSkills() {
        NacosSkillRepository d = require();
        return d == null ? List.of() : d.getAllSkills();
    }

    @Override
    public boolean skillExists(String skillName) {
        NacosSkillRepository d = require();
        return d != null && d.skillExists(skillName);
    }

    @Override
    public boolean save(List<AgentSkill> skills, boolean force) {
        log.warn("[skills] repository is read-only (official Nacos extension); save ignored");
        return false;
    }

    @Override
    public boolean delete(String skillName) {
        log.warn("[skills] repository is read-only (official Nacos extension); delete ignored");
        return false;
    }

    @Override
    public AgentSkillRepositoryInfo getRepositoryInfo() {
        NacosSkillRepository d = delegate;
        return d != null
                ? d.getRepositoryInfo()
                : new AgentSkillRepositoryInfo("nacos", "unavailable", false);
    }

    @Override
    public String getSource() {
        NacosSkillRepository d = delegate;
        return d != null ? d.getSource() : "nacos";
    }

    @Override
    public void setWriteable(boolean writeable) {
        // 官方实现只读, 仅透传不承诺生效
        NacosSkillRepository d = delegate;
        if (d != null) {
            d.setWriteable(writeable);
        }
    }

    @Override
    public boolean isWriteable() {
        return false;
    }

    @Override
    public void close() {
        NacosSkillRepository d = delegate;
        if (d != null) {
            try {
                d.close();
            } catch (Exception ignored) {
            }
        }
    }

    // ---------- 管理面板视图 ----------

    public Map<String, Object> view() {
        NacosSkillRepository d = require();
        List<Map<String, Object>> skills = new ArrayList<>();
        if (d != null) {
            for (AgentSkill s : d.getAllSkills()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", s.getName());
                m.put("description", s.getDescription());
                m.put("source", s.getSource());
                m.put("resources", List.copyOf(s.getResources().keySet()));
                skills.add(m);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reachable", d != null);
        out.put("knownSkillNames", knownSkillNames);
        out.put("loaded", skills);
        out.put("errors", lastErrors);
        out.put("refreshCount", refreshCount);
        out.put("refreshedAt", refreshedAt);
        out.put("cacheDir", workspace == null ? null : workspace.root().toString());
        List<String> cached = List.of();
        if (workspace != null) {
            try {
                cached = workspace.repository().getAllSkillNames();
            } catch (Exception e) {
                log.warn("[skills] cache listing failed: {}", e.toString());
            }
        }
        out.put("cachedSkills", cached);
        // 正在用缓存兜底: Nacos 不可达且目录里确实有货
        out.put("cacheFallback", d == null && !cached.isEmpty());
        return out;
    }

    private static String rootMessage(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) {
            c = c.getCause();
        }
        String m = c.getMessage();
        return m == null ? c.getClass().getSimpleName() : (m.length() > 200 ? m.substring(0, 200) : m);
    }
}
