# skill-agent 技能 workspace 缓存 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Nacos 下载的技能落盘为固定 workspace 缓存目录,Nacos 不可达时 Agent 从该目录加载技能,启动与运行不依赖 Nacos。

**Architecture:** 双仓库注册(框架按注册顺序合并,后注册覆盖同名先注册):`FileSystemSkillRepository`(缓存树,低优先)+ 现有 `RefreshableSkillRepository`(Nacos,高优先);refresh 成功后把技能回写缓存树,失败/缺失按规则清理;框架物化区固定到 `<work-dir>/runtime`。读取、目录树序列化/反序列化全部复用 agentscope 2.0.4 框架实现。

**Tech Stack:** Java 17 · Spring Boot(webflux) · agentscope-core / agentscope-extensions-nacos-skill 2.0.4 · nacos-client 3.2.1 · JUnit 5 + Mockito(新增,测试域)

**Spec:** `docs/superpowers/specs/2026-11-20-skill-workspace-cache-design.md`

## Global Constraints

- 不新增任何运行期依赖;仅 `spring-boot-starter-test`(scope=test,版本由 Boot BOM 管理)。
- 缓存根目录配置键 `skill-agent.skill-work-dir`,默认 `./data/skills`;布局:根目录本身=缓存技能树,`<root>/runtime`=框架物化区。
- FS 仓库参数固定:`new FileSystemSkillRepository(root, true, "nacos-cache", false)`(writeable 仅为本计划回写用;source/非 lazy 为规格拍板)。
- 注释与日志风格随仓库现有中文风格。
- 本仓库当前无版本控制:各任务以 `mvn -pl skill-agent test`(在 `agent-harness/` 下执行)全绿收尾,不写 commit 步骤。若用户先执行了 `git init`,则在同样位置补 commit。

## File Structure

| 文件 | 动作 | 职责 |
|---|---|---|
| `skill-agent/pom.xml` | 修改 | +spring-boot-starter-test(test) |
| `src/main/java/com/example/skillagent/config/SkillAgentProperties.java` | 修改 | +`skillWorkDir` 组件(默认 `./data/skills`) |
| `src/main/java/com/example/skillagent/skill/SkillWorkspace.java` | 新建 | 工作区准备(建目录/清 runtime/建 FS 仓库)与路径持有 |
| `src/main/java/com/example/skillagent/skill/RefreshableSkillRepository.java` | 修改 | refresh 内缓存同步 + prune + view() 新字段 |
| `src/main/java/com/example/skillagent/config/SkillAgentConfiguration.java` | 修改 | workspace bean、双仓库注册顺序、skillWorkDir 接线 |
| `src/main/resources/application.yml` | 修改 | `skill-work-dir` 显式条目 |
| `src/test/java/com/example/skillagent/skill/SkillWorkspaceTest.java` | 新建 | Task 1 测试 |
| `src/test/java/com/example/skillagent/skill/RefreshableSkillRepositoryCacheSyncTest.java` | 新建 | Task 2/3 测试 |

---

### Task 1: Workspace 基座(测试脚手架 + 目录准备)

**Files:**
- Modify: `skill-agent/pom.xml`(dependencies 末尾)
- Create: `src/main/java/com/example/skillagent/skill/SkillWorkspace.java`
- Modify: `src/main/java/com/example/skillagent/config/SkillAgentProperties.java`
- Test: `src/test/java/com/example/skillagent/skill/SkillWorkspaceTest.java`

**Interfaces:**
- Consumes: 无(首个任务)
- Produces:
  - `public record SkillWorkspace(FileSystemSkillRepository repository, Path root, Path runtimeDir)`
  - `public static SkillWorkspace prepare(Path root) throws IOException` —— 语义:
    1. `Files.createDirectories(root)` 与 `Files.createDirectories(runtimeDir)`(`runtimeDir = root.resolve("runtime")`,FS 仓库构造要求目录已存在);
    2. 删除 `runtimeDir` 下全部内容(递归),保留 `runtimeDir` 本身;
    3. `repository = new FileSystemSkillRepository(root, true, "nacos-cache", false)`;
    4. 不动 root 下其他内容(缓存树原样保留)。
  - `SkillAgentProperties` 新组件:`@DefaultValue("./data/skills") String skillWorkDir`(加在 record 参数表末尾)。

- [ ] **Step 1: pom 加测试依赖**

`skill-agent/pom.xml` `<dependencies>` 末尾加:

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-test</artifactId>
    <scope>test</scope>
</dependency>
```

Run: `mvn -q -pl skill-agent test`(在 `agent-harness/` 目录);Expected: BUILD SUCCESS(无测试也通过,证明脚手架可用)。

- [ ] **Step 2: 写失败测试 `SkillWorkspaceTest`**

用 JUnit5 `@TempDir Path tmp`。测试与断言:

```java
@Test
void prepareCreatesDirsAndRepository() {
    SkillWorkspace ws = SkillWorkspace.prepare(tmp.resolve("skills"));
    assertTrue(Files.isDirectory(ws.root()));
    assertTrue(Files.isDirectory(ws.runtimeDir()));
    assertEquals(ws.root().toAbsolutePath().normalize(),
            ws.repository().getRepositoryInfo().location());
    // runtime/ 存在但不含 SKILL.md, 不得被当作技能(Review Focus 3)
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

    SkillWorkspace.prepare(root);

    assertFalse(Files.exists(root.resolve("runtime/abcd-123")));
    assertTrue(Files.exists(root.resolve("runtime")));
    assertTrue(Files.exists(cached.resolve("SKILL.md")));
    assertEquals(List.of("invoice-formatter"), wsNames(root)); // repository().getAllSkillNames()
}
```

(`wsNames` 为测试内私有小工具:`SkillWorkspace.prepare(root).repository().getAllSkillNames()`。)

- [ ] **Step 3: 跑测试确认编译失败(类不存在)**

Run: `mvn -q -pl skill-agent test`;Expected: 编译错误 `cannot find symbol: SkillWorkspace`。

- [ ] **Step 4: 实现 `SkillWorkspace`**

按 Interfaces 语义实现。清 runtime 用 `Files.walk` 逆序删除(参考 `RefreshableSkillRepository` 同款思路);record javadoc 写明"root=缓存技能树, runtime=框架物化区, 启动清空安全(此时无活跃请求)"。

- [ ] **Step 5: 加 `skillWorkDir` 配置组件并跑通**

`SkillAgentProperties` record 参数表末尾加 `@DefaultValue("./data/skills") String skillWorkDir`。确认无手工构造点(已核实:仅 Spring 绑定)。

Run: `mvn -q -pl skill-agent test`;Expected: 两个测试 PASS。

---

### Task 2: refresh() 缓存同步规则

**Files:**
- Modify: `src/main/java/com/example/skillagent/skill/RefreshableSkillRepository.java`
- Test: `src/test/java/com/example/skillagent/skill/RefreshableSkillRepositoryCacheSyncTest.java`

**Interfaces:**
- Consumes: `SkillWorkspace`(Task 1)——本任务测试直接用 `SkillWorkspace.prepare(...)` 造缓存仓库
- Produces:
  - 构造器改为 `public RefreshableSkillRepository(Supplier<NacosSkillRepository> factory, List<String> knownSkillNames, @Nullable SkillWorkspace workspace)`(workspace 为 null 时同步/剪枝整体跳过,面板缓存字段为空;原 2 参构造删除)。
  - `refresh()` 内新增同步语义(规则见 Step 3)。

- [ ] **Step 1: 写测试骨架与失败用例(回写)**

测试公共夹具:

```java
// AiService 用 Mockito mock; 未配 version/label 时官方 repo 走 downloadSkillZip(name)
AiService ai = mock(AiService.class);
when(ai.downloadSkillZip(anyString())).thenAnswer(inv -> zipFor(inv.getArgument(0)));
// zipFor(name): 构造合法技能 zip —— 唯一条目 "＜name＞/SKILL.md",
// 内容 "---\nname: <name>\ndescription: d\n---\nbody of <name>\n" (UTF-8)
Supplier<NacosSkillRepository> factory =
        () -> new NacosSkillRepository(ai, "public", new Properties(), KNOWN);
RefreshableSkillRepository repo =
        new RefreshableSkillRepository(factory, KNOWN, SkillWorkspace.prepare(root));
```

失败用例:

```java
@Test
void refreshWritesBackDownloadedSkillToCache() throws Exception {
    when(ai.downloadSkillZip("alpha")).thenReturn(zipFor("alpha"));
    repo.refresh();
    assertTrue(Files.exists(root.resolve("alpha/SKILL.md")));
}
```

Run: `mvn -q -pl skill-agent test -Dtest=RefreshableSkillRepositoryCacheSyncTest`;Expected: FAIL(构造器签名不符/断言不过)。

- [ ] **Step 2: 补齐其余规则用例(先全部失败)**

同一测试类追加,每条一个测试方法:

```java
@Test void missingInNacosDeletesCacheEntry()   // 预置 root/alpha/;ai 抛
    // new NacosException(NacosException.NOT_FOUND, "gone") → refresh 后 root/alpha 不存在

@Test void transientErrorKeepsCacheEntry()      // 预置 root/alpha/;ai 抛
    // new NacosException(NacosException.OTHER_ERR_CODE(非404), "boom") → root/alpha/SKILL.md 保留,
    // view().errors 含 alpha

@Test void unreachableSkipsAllSyncAndPrune()    // factory 抛 RuntimeException(模拟 AiService 建不出来);
    // 预置 root/alpha/(已知)与 root/ghost/(不在 KNOWN) → 二者均保留

@Test void prunesCacheDirsOutsideKnownNames()   // delegate 可达, 预置 root/ghost/ → refresh 后删除

@Test void cacheSaveFailureDoesNotAbortRefresh() // zip 合法但让 save 失败(对 workspace.repository()
    // 用 spy 或只读目录均可) → refresh 正常完成, view().errors 记 "alpha" 且值含 "cache sync failed",
    // 其余已知技能照常回写
```

错误分类映射(官方 repo 行为,已核实):`NOT_FOUND` → 官方转为 `IllegalArgumentException`;其余 `NacosException` → `RuntimeException`;返回 null 视为缺失。据此:

- `getSkill(name)` 返回 null 或抛 `IllegalArgumentException` → **明确不存在** → `cacheRepo.delete(name)`(不存在时 false,忽略);
- 其他异常 → **瞬时错误** → 保留缓存,错误照常入 `lastErrors`(现状行为);
- 成功 → `cacheRepo.save(List.of(skill), true)`;返回 false 或抛异常 → `lastErrors.put(name, "cache sync failed: …")`,继续循环;
- 以上清理/回写仅当 delegate ≠ null;delegate == null 时全部跳过。

- [ ] **Step 3: 实现同步逻辑**

在 `refresh()` 的逐技能循环内按上述映射加同步分支,循环后加 prune:`delegate != null` 时,遍历 `workspace.root()` 直接子目录(含 `SKILL.md` 的才算技能目录),名字 ∉ `knownSkillNames` 的 `cacheRepo.delete(name)`;单个技能或单目录处理异常只记日志,不向外抛。javadoc 补"Nacos 唯一事实源 + stale-while-error + 抖动不洗缓存"三条纪律。

- [ ] **Step 4: 跑测试全绿**

Run: `mvn -q -pl skill-agent test`;Expected: 全部 PASS(含 Task 1)。

---

### Task 3: 装配接线与面板可观测

**Files:**
- Modify: `src/main/java/com/example/skillagent/config/SkillAgentConfiguration.java`
- Modify: `src/main/java/com/example/skillagent/skill/RefreshableSkillRepository.java`(view)
- Modify: `src/main/resources/application.yml`
- Test: `RefreshableSkillRepositoryCacheSyncTest.java`(追加 view 用例)

**Interfaces:**
- Consumes: `SkillWorkspace.prepare`(Task 1)、三参构造器与同步( Task 2)
- Produces:
  - `@Bean public SkillWorkspace skillWorkspace(SkillAgentProperties props)`(prepare 失败抛 `IllegalStateException`,带中文日志"创建/清理技能 workspace 失败")
  - `view()` 新增键:`cacheDir`(String,workspace null 时为 null)、`cachedSkills`(List<String>,目录内技能名)、`cacheFallback`(boolean,`delegate == null && !cachedSkills.isEmpty()`)。

- [ ] **Step 1: 写 view 失败用例**

```java
@Test void viewExposesCacheState() {
    // 场景1: delegate 可达 → cacheFallback=false, cachedSkills 含已回写技能
    // 场景2: factory 抛异常使其不可达(缓存已有 alpha) → cacheFallback=true,
    //        reachable=false, loaded 为空但 cachedSkills=["alpha"]
    //        (测试断言这些键;view() 其余既有键语义不变)
}
```

Run: `-Dtest=RefreshableSkillRepositoryCacheSyncTest`;Expected: FAIL。

- [ ] **Step 2: 实现 view() 扩展**

按 Interfaces 键名实现。

- [ ] **Step 3: 接线 `SkillAgentConfiguration`**

- 新增 `skillWorkspace` bean(由 `props.skillWorkDir()` 得到 root);
- `skillRepository(...)` bean 改为注入 `SkillWorkspace`,三参构造 `RefreshableSkillRepository`;
- `skillAgent(...)`:改为
  ```java
  .skillRepository(workspace.repository())   // 低优先: 缓存兜底
  .skillRepository(skillRepository)          // 高优先: Nacos 覆盖同名
  .skillWorkDir(workspace.runtimeDir())
  ```
  (`workspace` 作为参数注入;注册顺序即优先级,勿调换)
- `application.yml` 的 `skill-agent:` 下加 `skill-work-dir: ./data/skills`(`# 技能缓存工作区: Nacos 不可达时的兜底加载目录` 注释)。

- [ ] **Step 4: 全量验证**

Run: `mvn -q -pl skill-agent test && mvn -q -pl skill-agent package -DskipTests`;Expected: 均 SUCCESS。

---

### Task 4: 本机端到端验证(真 Nacos3,手动)

**Files:** 无(验证任务;若暴露缺陷,回到对应任务修并补测试)

**Interfaces:**
- Consumes: 全部前序任务
- Produces: 验证记录(贴入任务汇报,不落文件)

- [ ] **Step 1: Nacos 在线验证**

启动 nacos 容器 → `mvn -q -pl skill-agent spring-boot:run`(或 IDE)→
`curl -s localhost:8884/api/skills | jq '{reachable, loaded: .loaded | length, cacheDir, cachedSkills, cacheFallback}'`
Expected: `reachable=true`、`cacheFallback=false`、seed 技能 `invoice-formatter` 回写出现:
`find ./data/skills -maxdepth 2 -name SKILL.md` 列出 `./data/skills/invoice-formatter/SKILL.md`;`runtime/` 存在且初始为空(未对话)。

- [ ] **Step 2: Nacos 离线验证(核心场景)**

`docker stop <nacos容器>` → 重启 skill-agent →
Expected: 进程正常启动;`GET /api/skills` 显示 `reachable=false`、`cacheFallback=true`、`cachedSkills=["invoice-formatter", …]`。
发一轮对话(走 `POST` ChatController 现有接口)→ Expected: 系统提示词技能目录来自缓存版,`load_skill_through_path` 可读,回复带技能格式(观察 SSE 事件或返回文本)。

- [ ] **Step 3: 恢复验证**

`docker start <nacos容器>` → `POST /api/skills/refresh` → Expected: `reachable=true`,回写覆盖缓存,`cacheFallback=false`。清理:停容器时顺带 `docker start` 复原,不留副作用。

---

## Review Focus

规格隐含、但容易被漏测的失效模式(每条已在括号内落到具体任务测试/步骤钉死):

1. Nacos 抖动(瞬时错误)被误判为"技能已删",把缓存洗掉 → Task 2 `transientErrorKeepsCacheEntry`。
2. 配置里删掉的技能名,其陈旧缓存永久驻留、继续进提示词 → Task 2 `prunesCacheDirsOutsideKnownNames`。
3. `runtime/` 物化目录(内含嵌套 SKILL.md)被 FS 仓库扫成技能 → Task 1 `prepareCreatesDirsAndRepository` 的空列举断言。
4. 单技能缓存写失败(权限/磁盘)导致整轮 refresh 抛出、面板不可用 → Task 2 `cacheSaveFailureDoesNotAbortRefresh`。
5. 首次部署缓存为空且 Nacos 恰好不可达:必须无技能正常启动而非崩溃 → Task 4 Step 2 前置情形(Task 1 `prepare` 对空目录不抛已部分覆盖;全链路在 e2e 观察)。
