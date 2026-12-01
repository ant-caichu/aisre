# skill-agent — Nacos 托管 Agent Skill 的下载与热更

agent-harness 第四个模块, 演示 **技能(Skill)不在代码里, 而在 Nacos 上**:
应用启动后经官方扩展从本地 Nacos 3 下载技能包, agent 按需激活(`load_skill_through_path`),
控制台改技能 → 刷新 → **下一轮对话行为即变**, 全程 SSE 可见。

## 组成与数据流

```
Nacos 3.3.0(本地 docker, Skill Registry)
   │  AiService.downloadSkillZip(name)  ← agentscope-extensions-nacos-skill(官方)
   ▼
NacosSkillRepository ──包装── RefreshableSkillRepository(可重建 delegate = 热更开关)
   │  builder.skillRepository(repo)
   ▼
ReActAgent(skill-agent)  DynamicSkillMiddleware 每轮重建技能目录 + load_skill_through_path 工具
   │  streamEvents → SSE(react-agent 同款词表)
   ▼
前端: Nacos 技能面板 + 循环流 + ⚡技能激活高亮
```

要点(实测口径):
- 官方扩展**只读**且**无服务端 list** API → 技能名走配置 `skill-agent.skill-names`
  (+ seed 技能名自动并入); 热替换靠 `RefreshableSkillRepository` 重建实例。
- `nacosAiTransportMode=http`: skill 通道走 HTTP, 必须显式设置(官方示例口径)。
- frontmatter 缩进续行坑由官方扩展自动折叠修复, 我们生成的 seed 直接用 flat 格式。

## 快速开始

前置: 本地 Nacos 3(≥3.2.0)运行中, 且已有一个**已发布(online)**的技能
(如控制台 AI Registry 里发布 `my-test-skill`)。

```bash
cd agent-harness && mvn -q -DskipTests package
cd skill-agent && java -jar target/skill-agent-0.1.0-SNAPSHOT.jar   # 默认端口 8884
```

连接参数在 `application.yml` 的 `skill-agent.nacos.*`(serverAddr/namespace/username/password,
env 变量可覆盖 NACOS_SERVER_ADDR / NACOS_USERNAME / NACOS_PASSWORD / NACOS_NAMESPACE)。

浏览器 <http://localhost:8884>: 左面板列出 Nacos 下载到的技能; 点建议问题或自由提问。

## 三条演示剧本

1. **下载可见**: 打开页面, 技能面板显示 `my-test-skill`(source=nacos@…)+ 错误列表(若有)。
   curl 版: `curl -s localhost:8884/api/skills | python3 -m json.tool`
2. **激活可见**: 提问触发技能 → 循环流出现紫色 `⚡ 技能激活 load_skill_through_path`
   的 action/observation(观察内容就是 SKILL.md 正文!), agent 回答严格遵循技能规范。
3. **热更可见**: Nacos 控制台改技能描述/正文(或发布新版本)→ 面板点⟳刷新(等价
   `POST /api/skills/refresh`)→ 再提问 → 观察内容已变, agent 行为随之变。
   **不用重启应用。**

## seed 技能(invoice-formatter)

`skill-agent.seed.enabled=true` 时启动尝试自动发布(admin API: 登录→upload zip→submit,
pipeline 默认关闭即上线; 幂等: 已存在跳过)。admin 端点形态随 Nacos 版本有漂移风险,
任何一步失败只降级为面板提示——此时用两条手工路:
- `GET /api/skills/seed.zip` 下载标准技能包 → 控制台 "Upload ZIP" → 提交发布;
- 或 `POST /api/skills/seed` 重试自动发布(返回状态+面板快照)。

seed 内容: "开票摘要排版规范" SKILL.md + `references/template.md` 模板 ——
提问"帮客户C001的订单SO-9001开一张发票"即可看到技能前后输出格式差(没有技能时 agent
自由发挥, 有技能则逐条按模板)。

## 加一个新技能(接入你团队真实技能库)

1. Nacos 控制台 AI Registry → Skill: 上传/创建你的技能并发布(SKILL.md frontmatter:
   name + description, description 决定模型何时加载它, 写清触发场景)。
2. `application.yml` 的 `skill-agent.skill-names` 加一行技能名。
3. 重启或等 TTL——就这样, 代码零改动。

## API 一览

| 端点 | 说明 |
|---|---|
| `POST /api/chat/stream` `{sessionId,message}` | SSE 循环流(词表同 react-agent) |
| `POST /api/chat` | 阻塞版最终回答 |
| `GET /api/skills` | 面板数据: reachable/loaded/errors/refreshCount |
| `POST /api/skills/refresh` | 重建仓库 delegate(热更开关) |
| `GET /api/skills/seed.zip` | 标准 seed 技能包(控制台可传) |
| `POST /api/skills/seed` | 重试自动 seed 发布 |

## 坑位记录(实测)

- 技能未发布(仅草稿)时 `downloadSkillZip` 失败 → 面板 errors 里可见原因;
  去控制台 submit(关 pipeline 时直接上线)。
- namespace 用 `public` 字面值(容器默认); AiService 创建失败不炸启动, 面板显示不可达。
- 官方 repo 的 version/label 固定可经 `agentscope.nacos.skill.version` 属性传
  (RefreshableSkillRepository 工厂处 properties 参数, 默认空=latest)。
- 与示例工程同款边界: 单实例 state 文件、无鉴权 demo、seed 会写 Nacos(幂等)。
