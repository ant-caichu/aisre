# multi-agent 模块设计：主从协作流水线（搜索→写作→审查→主出 HTML）

日期: 2026-11-20 · 状态: 实施中(计划已批准)

## 意图

agent-harness 第三范式演示。主 agent 做意图识别与任务派发；三个子 agent 分工：
searcher(mock 语料检索)、writer(整合起草, 用户确认"协作"系笔误)、reviewer(审校)；
终稿由主 agent 输出单文件 HTML。前端四泳道直播协作全程 + iframe 实时预览报告。

## 框架机制(本地 2.0.4 源码实证, 与最初设想的差异已修正)

- 注册: `toolkit.registration().subAgent(provider[, SubAgentConfig]).apply()`；
  工具名默认 `call_<agentName小写>`(SubAgentTool.sanitizeName)。
- 事件转发: `SubAgentConfig.forwardEvents` 默认 true → SubAgentTool 内部走 **v1
  `agent.stream()`**, 把每个 v1 Event `{type, message(Msg), last, source}` **序列化为 JSON**,
  以 `ToolResultBlock(TextBlock(json))` 经 `ToolEmitter.emit` 发出 → 主流上表现为
  `TOOL_RESULT_DATA_DELTA`(getData()=TextBlock, getToolCallName()=call_*)。
  **转发 JSON 内 EventSource 为空, 泳道归属由父事件的 toolCallName 判定**（本设计关键修正）。
- 增量: `StreamOptions.builder().incremental(true).includeReasoningChunk(true)
  .includeActingChunk(true)`; isLast 的全量事件与增量块二选一渲染(见流后跳过 last 防重复)。
- 块 JSON 字段: text→`text`; thinking→`thinking`/`text`; tool_use→`name`,`input`;
  tool_result→`name`,`state`,`output[]`。
- 子 agent 实例由 `SubAgentProvider.provide()` 每次调用新建(工厂语义, 线程安全设计)。

## 流水线与提示词

main: 意图识别(首段思考) → ask `call_searcher` → 材料交 `call_writer` → 初稿+目标交
`call_reviewer` → `VERDICT: REVISE` 则带意见重派 writer(≤2 轮) → PASS 后主 agent 亲自输出
`<!DOCTYPE html>` 单文件(内联 CSS)。searcher 挂 `web_search`/`read_document`(mock 语料:
多智能体主题簇 + 干扰簇)。审查输出首行固定 `VERDICT: PASS|REVISE`。

## API

- `POST /api/multi/run {goal, sessionId?}` → SSE。事件 = 主循环词表
  (round_start/thought/action/observation/answer/result/done/error/limit) + 载荷新增
  **`agent` 泳道字段**(main/searcher/writer/reviewer) + **`spawn`**(子 agent 亮相:
  主泳道对 call_* 的 TOOL_CALL_START 即派发时刻, 同时合成 spawn)。
- `GET /api/multi/report/{sid}` → text/html(每次成功运行落盘 `data/reports/<sid>.html`)。
- 入参校验/白名单/错误兜底与 react-agent 同款(修好的模式不许在新模块重犯)。

## 前端

单文件 index.html：左四泳道列(main 常驻 + 子 lane 按需出现, thought/action/observation 着色),
顶五阶段进度条(意图→搜索→写作→审查→HTML), 右侧 iframe srcdoc 实时预览 + 报告链接。

## 验证断言

一次运行后: ①main 泳道出现 call_searcher/call_writer/call_reviewer 的 action(带派发参数);
②searcher 泳道出现 web_search 的 action/observation; ③≥1 个 spawn; ④result 以
`<!DOCTYPE html>` 开头; ⑤report 端点 200 text/html; ⑥浏览器四泳道流式 + 预览可用。

## 已知边界

- 子 agent 会话用 SubAgentConfig 默认 InMemory store(主传 conversation_id 才续话)。
- writer/reviewer 是"无工具纯推理"子 agent, 其泳道只有 thought/answer。
- 编排纪律靠提示词(非硬编码状态机)——这是框架原生 SubAgentTool 路线的自然形态;
  要确定性流水线请对照 plact-agent。
