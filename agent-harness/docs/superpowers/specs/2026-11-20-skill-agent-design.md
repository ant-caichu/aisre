# skill-agent 模块设计（Nacos 3 托管 Agent Skill 的下载与热更）

日期: 2026-11-20 · 状态: 实施完成待验收 · 用户已批准计划(含两次澄清)

## 意图

补齐 agent-harness 的第四种工程视角: **能力的集中托管与动态分发**。技能(SKILL.md+资源)
不发版、不重启, 存放在本地 Nacos 3.3.0 Skill Registry; agent 运行时下载、按需激活、
控制台改完热更。用户指定: 主角是其已在 Nacos 发布的 `my-test-skill`; 附启动自动 seed
兜底技能 invoice-formatter。

## 关键选型(调研后修正)

- **官方扩展而非自研**: 调研确认 `io.agentscope:agentscope-extensions-nacos-skill:2.0.4`
  存在(类 `io.agentscope.core.nacos.skill.NacosSkillRepository`, AiService zip 下载 +
  Nacos 导出 frontmatter 兼容折叠 + 只读)。实施从计划里的"自实现仓库"切换为官方实现,
  计划预留的"换实现体不换接口"条款生效。自研两文件已删除。
- **RefreshableSkillRepository 包装层**(唯一新增抽象): 官方 repo 已加载技能不自动热替换,
  重建 delegate 实现 `POST /api/skills/refresh` 语义; 同时承担错误收集(面板 errors)与
  Nacos 不可达空转降级。DynamicSkillMiddleware 每轮 call 重取仓库 → 换 delegate 后
  下一轮对话生效。
- **连接细节**: Properties 必含 `nacosAiTransportMode=http`(官方示例口径);
  serverAddr/namespace/username/password 走 `skill-agent.nacos.*`(env 可覆盖)。
- **技能名单显式配置**: 官方扩展无服务端 list → `skill-agent.skill-names` + seed 名并入
  knownSkillNames 构造参数。
- **seed 双轨**: 自动发布(admin HTTP: login→upload→submit, 全链路 try/catch 降级)
  + `GET /api/skills/seed.zip` 手工上传兜底; 幂等检查后才写。

## API/前端/演示剧本

见模块 README(`POST /api/chat/stream` 循环流同 react-agent; `GET/POST /api/skills*`
面板三件套; 前端左技能面板右循环流, load_skill_through_path 紫色高亮;
三剧本: 下载可见/激活可见/热更可见)。

## 验证断言(对真实容器)

1. 整树 `mvn package` 五模块过。
2. 起 9094 → `GET /api/skills`: reachable=true 且 loaded 含 my-test-skill
   (或 errors 给出确切原因——草稿未发布/鉴权, 面板如实反映即算通道验证通过, README 有修复指引)。
3. `POST /api/chat/stream` 技能对口提问: SSE 出现
   `action toolName=load_skill_through_path` + `observation SUCCESS 含 SKILL.md 正文`。
4. seed: 首启日志出 `[seed] …` 状态; 若 admin 形态不符, `GET /api/skills/seed.zip` 200 +
   zip 内 `invoice-formatter/SKILL.md` 存在。
5. 前端页 200。
测毕停实例。凭证在 yml(用户自填)与 README 示例中不扩散。
