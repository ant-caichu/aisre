# skill-agent 生产环境技能 workspace 目录(本地缓存)设计

日期: 2026-11-20 · 规模: 小改动 · 路线: C(已与用户敲定)

## 意图与动机

生产环境中 Nacos3 可能不可用。当前实现的启动路径强依赖 Nacos:`RefreshableSkillRepository`
delegate 为 null 时所有方法空转,Agent 无技能运行;官方 `NacosSkillRepository` 下载链路纯内存,
技能文件只在对话时由 `DynamicSkillMiddleware` 物化到随机临时目录(`agentscope-skill-workdir-*`),
进程退出即删。

目标: 给 Agent 一个固定的 workspace 目录,**从 Nacos 拉到的技能落盘为缓存;启动与运行期
Nacos 不可达时,Agent 默认从该目录加载技能,不受影响**。

## 已确认的决策(用户)

- workspace 是**纯缓存**:生产不人工干预目录内容,Nacos 是唯一事实源。
- 硬性要求: Nacos3 挂了不影响 Agent 启动(与技能可用性)。

## 目标 / 非目标 / 反目标

- 目标: Nacos 不可达时照常带技能;目录内容=标准技能树,可挂卷、可运维查看;文件路径稳定。
- 非目标: 不做本地优先/人工投放技能;不改官方 Nacos 扩展;不做多实例缓存同步。
- 反目标: 陈旧缓存长期顶着新 Nacos 不放行(Nacos 活着必须 Nacos 说话);
  Nacos 短暂抖动把缓存洗掉。

## 方案概要(路线 C)

双仓库注册 + refresh 回写 + 固定物化目录。读取侧完全复用框架
`FileSystemSkillRepository`,自定义代码只有装配与同步规则。

### 仓库优先级(框架语义,已核实)

`DynamicSkillMiddleware.reloadSkills` 按注册顺序遍历仓库、同名**后注册覆盖先注册**。
因此注册顺序 = `[FileSystemSkillRepository(缓存, 低), RefreshableSkillRepository(Nacos, 高)]`:

- Nacos 可达: 同名技能以 Nacos 内存版为准,缓存只是刚写好的副本;
- Nacos 不可达: 包装层空转返回空,缓存版顶上,启动/对话零网络依赖;
- Nacos 有但单个技能拉取失败(非"不存在"): 缓存旧版继续服务(stale-while-error)。

### 目录布局

配置项 `skill-agent.skill-work-dir`,默认 `./data/skills`(与 `state-dir: ./data/sessions` 同风格):

```
./data/skills/                 # FS repo baseDir,同时是 skillWorkDir 的父目录
├── <skill-name>/
│   ├── SKILL.md               # 框架 save() 写出: frontmatter + 正文
│   └── <资源文件…>             # base64: 前缀资源解码为二进制原文件
└── runtime/                   # builder.skillWorkDir(runtime): 框架物化区
```

### 同步规则(在 `RefreshableSkillRepository.refresh()` 内实现)

delegate(Nacos)构造成功时,逐已知技能:

- `getSkill(name)` 成功 → `cacheRepo.save(List.of(skill), true)` 回写;
- 明确"不存在/无在线版本" → `cacheRepo.delete(name)`;
- 瞬时异常(超时/5xx) → 保留缓存,记入面板 errors(现状行为不变);
- 额外清理: 缓存树中不在已知名单内的目录一并删除(名单=配置 skill-names ∪ seed)。

delegate 构造失败(Nacos 整体不可达) → **跳过全部清理**,只保留现有缓存。

### 启动装配(`SkillAgentConfiguration`)

1. `Files.createDirectories(workDir)` 与 `runtime/`(FS repo 构造要求目录已存在;空目录合法);
2. 启动时清空 `runtime/*`(框架对 caller 提供的 workDir 不做回收,签名目录会跨重启累积;
   启动期无活跃请求,清空安全)——**我的决定**;
3. `new FileSystemSkillRepository(workDir, true, "nacos-cache", false)`——writeable 仅用于
   包装层回写;lazy=false 与现行为一致(全量入内存,技能量小)——**我的决定**;
4. builder 改为 `.skillRepository(fsRepo).skillRepository(refreshable)`(追加顺序即优先级)
   并 `.skillWorkDir(runtime)`;
5. `RefreshableSkillRepository` 构造函数增加 `cacheRepo` 参数;`view()` 增加缓存目录路径与
   缓存技能数,管理面板可见"当前是 Nacos 版还是缓存兜底版"。

### 失败与边界

- 首次启动且 Nacos 不可达: 缓存为空 → Agent 无技能启动(现状一致,无回退可用),面板提示。
- seed 链路不变: 先发 Nacos 再 refresh,成功即入缓存。
- `load_skill_through_path` 在缓存版技能上读 `originDir`(稳定绝对路径);Nacos 版读物化区
  `runtime/<签名>/skills/…`,内容不变则目录不变。

## 备选方案(已否)

- **A: 只配 `skillWorkDir`** —— 路径固定了但启动仍依赖 Nacos 拉取,核心诉求不满足;
  其目录配置作为 C 的零件保留。
- **B: 包装层内自定义 JSON 缓存(metadata/content/resources → `skill.json`)** —— 单仓库改动集中,
  但私有格式不可读、无 originDir 稳定路径红利,且序列化/反序列化全要自己维护。

## 留给实现者的自由度

- errors/面板字段命名;日志措辞;runtime 清空的具体实现方式(遍历删除即可)。
