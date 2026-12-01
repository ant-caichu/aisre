package com.example.skillagent.skill;

import io.agentscope.core.skill.repository.FileSystemSkillRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 技能工作区: Nacos 下载技能的本地缓存根。
 *
 * <p>布局(目录即契约):
 * <pre>
 * root/                 ← FS 仓库 baseDir, 缓存技能树 &lt;skill-name&gt;/SKILL.md + 资源
 * └── runtime/          ← 传给 ReActAgent.skillWorkDir 的框架物化区
 * </pre>
 *
 * <p>root 本身保留嵌套 runtime/ 而无 SKILL.md, FS 仓库列举会跳过它。
 * runtime/ 在启动准备时整体清空: 此时进程尚无活跃请求, 删除安全; 框架对
 * caller 提供的 workDir 不做回收(内容寻址的签名子目录会跨重启累积), 由这里兜底。
 */
public record SkillWorkspace(
        FileSystemSkillRepository repository, Path root, Path runtimeDir) {

    private static final Logger log = LoggerFactory.getLogger(SkillWorkspace.class);

    /**
     * 准备缓存树目录与 runtime 物化区, 返回持有 FS 仓库与两条路径的工作区。
     *
     * <p>幂等: 目录已存在不报错; 缓存树内容原样保留(冷启动兜底依赖它)。
     */
    public static SkillWorkspace prepare(Path root) throws IOException {
        Path absRoot = root.toAbsolutePath().normalize();
        Path runtime = absRoot.resolve("runtime");
        Files.createDirectories(absRoot);
        deleteChildren(runtime);
        Files.createDirectories(runtime);
        // FS 仓库构造要求 baseDir 已存在, 故目录准备先行
        FileSystemSkillRepository repo =
                new FileSystemSkillRepository(absRoot, true, "nacos-cache", false);
        log.info("[skills] workspace prepared: cache={}, runtime={}", absRoot, runtime);
        return new SkillWorkspace(repo, absRoot, runtime);
    }

    private static void deleteChildren(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.comparingInt(Path::getNameCount).reversed())
                    .filter(p -> !p.equals(dir))
                    .forEach(
                            p -> {
                                try {
                                    Files.deleteIfExists(p);
                                } catch (IOException e) {
                                    log.warn("[skills] failed to delete {}: {}", p, e.toString());
                                }
                            });
        }
    }
}
