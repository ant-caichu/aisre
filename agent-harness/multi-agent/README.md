# multi-agent — 主从协作流水线（Coordinator + Searcher/Writer/Reviewer）

agent-harness 第三个范式模块：**Multi-Agent 协作**。主 agent（协调者）做意图识别与任务派发，
三个子 agent 分工检索/写作/审查，审查不过打回重写，终稿由主 agent 输出**单文件 HTML 报告**。

与 react-agent（边想边做）、plact-agent（先谋后动，人批准）相对：本模块的协作纪律**由提示词
约束、由框架 SubAgentTool 承载**——子 agent 是主 agent 的工具，编排权在模型手里，
工程侧只负责直播。

## 快速开始

```bash
cd agent-harness && mvn -q -DskipTests package
cd multi-agent
DASHSCOPE_API_KEY=sk-xxx java -jar target/multi-agent-0.1.0-SNAPSHOT.jar   # 默认端口 8883
```

浏览器打开 <http://localhost:8883>：四个泳道（Coordinator/Searcher/Writer/Reviewer）实时直播，
右侧 iframe 随主 agent 的正文流**边生成边渲染**最终 HTML 报告。一次完整协作约 3-6 分钟
（四个 agent、多轮思考；嫌慢把 `agentscope.dashscope.enable-thinking` 置 false 可加速一半，
代价是泳道里看不到思考流）。

## 机制（框架原生，非自造）

```
主 agent 的 Toolkit
├── call_searcher  ← SubAgentTool 包装 Searcher(挂 web_search/read_document)
├── call_writer    ← SubAgentTool 包装 Writer(无工具)
└── call_reviewer  ← SubAgentTool 包装 Reviewer(无工具)
```

- 注册: `toolkit.registration().subAgent(provider, SubAgentConfig).apply()`；
  provider 每次调用**新建子 agent 实例**（线程安全惯例）。
- 事件回流: `forwardEvents=true`（默认）时，子 agent 内部 v1 事件流被序列化成 JSON，
  **混入父流 `call_*` 工具的结果文本增量**里。本模块 `MultiEventSseMapper` 用花括号扫描器
  把 JSON 文档流逐个切开解析，映射成带 `agent` 字段的 SSE 事件——这是"一条流直播四个 agent"
  的实现核心。增量块直出、`last=true` 全量块去重、`AGENT_RESULT` 提取为交付正文。
- 派发可见: 主泳道的 `action`(DISPATCH) 事件带完整任务简报（转给子 agent 的 message 原文），
  评审 REVISE 后主 agent 会再派一次 writer（前端会出现第二个 writer spawn）。

### SSE 事件词表

| event | agent | 含义 |
|---|---|---|
| `round_start` / `thought` / `answer` / `result` | main | 主 agent 各阶段（result=最终 HTML） |
| `action`(DISPATCH) | main | 派发：toolName=call_*，toolArgs=任务简报 |
| `observation`(DELIVERY) | main | 收到子代理交付（state + 正文） |
| `spawn` | 子泳道 | 子代理上线 |
| `thought` / `action` / `observation` / `answer` | searcher/writer/reviewer | 子代理内部微循环直播 |
| `deliver` | 子泳道 | 子代理最终成稿 |
| `limit` / `error` / `done` | main | 熔断 / 异常兜底 / 收尾 |

## HTML 交付物

每次成功运行落盘 `data/reports/<sessionId>.html`，可直接打开：
`GET /api/multi/report/{sessionId}`（响应即 text/html；含防御性清洗，剥掉模型偶发的
markdown 围栏与前言）。

## curl 演示

```bash
BASE=localhost:8883
curl -N -X POST $BASE/api/multi/run -H 'Content-Type: application/json' \
  -d '{"sessionId":"demo-a","goal":"写一份关于多智能体协作在软件工程中的最新进展的简报, 要有数据点和出处"}'
# 耐心等 3-6 分钟; 或打开网页看直播
curl $BASE/api/multi/report/demo-a | head -5
```

想稳定触发 REVISE 回路（审查打回重写），用更苛刻的目标，例如
`"goal":"对比三种多智能体范式并给出选型决策树, 必须引用至少4篇材料"`。

## 如何加一个新子 agent（三步）

1. 写 prompt（yml `multi-agent.*-prompt`）与它的工具集（可选，参考 `SearchTools`）。
2. `MultiAgentConfiguration` 加一个 `SubAgentProvider` + 一段
   `registration().subAgent(provider, subConfig("call_xxx", "派发…").build()).apply()`。
3. 前端 `index.html` 的泳道区加一列 + 主 prompt 里写明何时派发（描述即路由依据）。

## 边界与坑（实测记录）

- 子代理会话存储用 SubAgentConfig 默认 InMemory：主 agent 在同一 sessionId 追问可续，
  但进程重启不恢复。
- 转发 JSON 混在工具结果文本里是框架当前实现的真实形态（曾按 DATA_DELTA 假设写错通道，
  E2E 取证后修正）——升级 agentscope 版本时 `MultiEventSseMapper` 是第一个要复验的类。
- 编排纪律靠提示词不是硬状态机；要确定性流程看 plact-agent。
- 协作轮次成本高（4 个模型角色 × 多轮思考），maxItersMain=12 是熔断保险，README 建议演示
  时不要连点。
