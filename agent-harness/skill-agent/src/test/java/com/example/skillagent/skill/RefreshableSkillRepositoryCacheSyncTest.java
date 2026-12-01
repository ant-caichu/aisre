package com.example.skillagent.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.alibaba.nacos.api.ai.AiService;
import com.alibaba.nacos.api.exception.NacosException;
import io.agentscope.core.nacos.skill.NacosSkillRepository;
import io.agentscope.core.skill.repository.FileSystemSkillRepository;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * refresh() 的缓存同步规则: 成功回写 / 明确缺失删除 / 瞬时错误保留 /
 * 不可达全跳过 / 名单外剪枝 / 单技能写失败不中断。
 *
 * <p>用 Mockito 桩 AiService + 真技能 zip 字节, 走官方 NacosSkillRepository 全链路
 * (下载→frontmatter 适配→AgentSkill), 缓存侧用真实 SkillWorkspace(@TempDir)。
 */
class RefreshableSkillRepositoryCacheSyncTest {

    private static final List<String> KNOWN = List.of("alpha");

    @TempDir
    Path tmp;

    Path root;
    AiService ai;
    Supplier<NacosSkillRepository> factory;
    SkillWorkspace workspace;
    RefreshableSkillRepository repo;

    @BeforeEach
    void setUp() throws IOException {
        root = tmp.resolve("skills");
        workspace = SkillWorkspace.prepare(root);
        ai = mock(AiService.class);
        factory = () -> new NacosSkillRepository(ai, "public", new Properties(), KNOWN);
        repo = new RefreshableSkillRepository(factory, KNOWN, workspace);
    }

    /** 构造官方扩展可解析的最小技能 zip: 唯一条目 <name>/SKILL.md。 */
    static byte[] zipFor(String name) throws IOException {
        String md = "---\nname: " + name + "\ndescription: d\n---\nbody of " + name + "\n";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            zos.putNextEntry(new ZipEntry(name + "/SKILL.md"));
            zos.write(md.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return bos.toByteArray();
    }

    /** 手工预置一个缓存技能目录(不经 Nacos)。 */
    void seedCacheDir(String name) throws IOException {
        Path dir = root.resolve(name);
        Files.createDirectories(dir);
        Files.writeString(
                dir.resolve("SKILL.md"), "---\nname: " + name + "\ndescription: d\n---\nb\n");
    }

    @Test
    void refreshWritesBackDownloadedSkillToCache() throws Exception {
        when(ai.downloadSkillZip(anyString())).thenAnswer(inv -> zipFor(inv.getArgument(0)));

        repo.refresh();

        assertTrue(Files.exists(root.resolve("alpha/SKILL.md")));
    }

    @Test
    void missingInNacosDeletesCacheEntry() throws Exception {
        seedCacheDir("alpha");
        when(ai.downloadSkillZip(anyString()))
                .thenThrow(new NacosException(NacosException.NOT_FOUND, "gone"));

        repo.refresh();

        assertFalse(Files.exists(root.resolve("alpha")));
    }

    @Test
    void transientErrorKeepsCacheEntry() throws Exception {
        seedCacheDir("alpha");
        when(ai.downloadSkillZip(anyString())).thenThrow(new NacosException(500, "boom"));

        repo.refresh();

        assertTrue(Files.exists(root.resolve("alpha/SKILL.md")));
        assertTrue(repo.view().get("errors") != null);
        assertEquals(List.of("alpha"), cachedSkillNames());
        @SuppressWarnings("unchecked")
        Map<String, String> errors = (Map<String, String>) repo.view().get("errors");
        assertTrue(errors.containsKey("alpha"));
    }

    @Test
    void unreachableSkipsAllSyncAndPrune() throws Exception {
        seedCacheDir("alpha");
        seedCacheDir("ghost");
        RefreshableSkillRepository noNacos =
                new RefreshableSkillRepository(
                        () -> {
                            throw new RuntimeException("ai service unavailable");
                        },
                        KNOWN,
                        workspace);

        noNacos.refresh();

        assertTrue(Files.exists(root.resolve("alpha/SKILL.md")));
        assertTrue(Files.exists(root.resolve("ghost/SKILL.md")));
    }

    @Test
    void prunesCacheDirsOutsideKnownNames() throws Exception {
        when(ai.downloadSkillZip(anyString())).thenAnswer(inv -> zipFor(inv.getArgument(0)));
        seedCacheDir("ghost");

        repo.refresh();

        assertFalse(Files.exists(root.resolve("ghost")));
        assertTrue(Files.exists(root.resolve("alpha/SKILL.md")));
    }

    @Test
    void cacheSaveFailureDoesNotAbortRefresh() throws Exception {
        when(ai.downloadSkillZip(anyString())).thenAnswer(inv -> zipFor(inv.getArgument(0)));
        FileSystemSkillRepository failing = mock(FileSystemSkillRepository.class);
        when(failing.save(anyList(), anyBoolean())).thenReturn(false);
        RefreshableSkillRepository broken =
                new RefreshableSkillRepository(
                        factory, KNOWN, new SkillWorkspace(failing, workspace.root(), workspace.runtimeDir()));

        broken.refresh();

        @SuppressWarnings("unchecked")
        Map<String, String> errors = (Map<String, String>) broken.view().get("errors");
        assertTrue(errors.get("alpha").contains("cache sync failed"));
    }

    @Test
    void viewExposesCacheState() throws Exception {
        when(ai.downloadSkillZip(anyString())).thenAnswer(inv -> zipFor(inv.getArgument(0)));
        repo.refresh();

        Map<String, Object> online = repo.view();
        assertEquals(Boolean.TRUE, online.get("reachable"));
        assertEquals(Boolean.FALSE, online.get("cacheFallback"));
        assertTrue(((List<?>) online.get("cachedSkills")).contains("alpha"));
        assertEquals(root.toString(), online.get("cacheDir"));

        RefreshableSkillRepository nacosDown =
                new RefreshableSkillRepository(
                        () -> {
                            throw new RuntimeException("ai service unavailable");
                        },
                        KNOWN,
                        workspace);
        Map<String, Object> offline = nacosDown.view();
        assertEquals(Boolean.FALSE, offline.get("reachable"));
        assertEquals(Boolean.TRUE, offline.get("cacheFallback"));
        assertEquals(List.of(), offline.get("loaded"));
        assertEquals(List.of("alpha"), offline.get("cachedSkills"));
    }

    private List<String> cachedSkillNames() {
        return workspace.repository().getAllSkillNames();
    }
}
