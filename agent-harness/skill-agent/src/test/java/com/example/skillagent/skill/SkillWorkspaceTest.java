package com.example.skillagent.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** SkillWorkspace.prepare 的目录语义: 建 root/runtime、清空 runtime、不动缓存树。 */
class SkillWorkspaceTest {

    @TempDir
    Path tmp;

    @Test
    void prepareCreatesDirsAndRepository() throws IOException {
        SkillWorkspace ws = SkillWorkspace.prepare(tmp.resolve("skills"));

        assertTrue(Files.isDirectory(ws.root()));
        assertTrue(Files.isDirectory(ws.runtimeDir()));
        assertEquals(
                ws.root().toAbsolutePath().normalize().toString(),
                ws.repository().getRepositoryInfo().getLocation());
        // runtime/ 存在但不含 SKILL.md, 不得被 FS 仓库当作技能目录
        assertEquals(List.of(), ws.repository().getAllSkillNames());
    }

    @Test
    void prepareClearsStaleRuntimeButKeepsCacheTree() throws IOException {
        Path root = tmp.resolve("skills");
        Path sig = root.resolve("runtime/abcd-123/skills/demo_nacos@public");
        Files.createDirectories(sig);
        Files.writeString(sig.resolve("SKILL.md"), "stale");
        Path cached = root.resolve("invoice-formatter");
        Files.createDirectories(cached);
        Files.writeString(cached.resolve("SKILL.md"), "---\nname: invoice-formatter\n---\nbody\n");

        SkillWorkspace ws = SkillWorkspace.prepare(root);

        assertFalse(Files.exists(root.resolve("runtime/abcd-123")));
        assertTrue(Files.exists(root.resolve("runtime")));
        assertTrue(Files.exists(cached.resolve("SKILL.md")));
        assertEquals(List.of("invoice-formatter"), ws.repository().getAllSkillNames());
    }
}
