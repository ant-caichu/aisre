# AgentScope Java 2.0 知识图谱 Agent — 调研与示例设计

**日期：** 2026-12-01
**状态：** 已实现（`knowledge-graph-agent` 模块）
**版本：** AgentScope Java 2.0.4 / Spring Boot 4.0.1 / Java 17

## 1. 问题

`knowledge-reasoning-agent` 做的是“文本 chunk + BM25 + prompt”的 RAG：知识以自然语言片段进入上下文，没有显式的实体和关系。本模块要回答：

> 如何从语料抽取实体和关系，用内存邻接表建图，查询子图，再把图查询结果交给大模型推理？

目标不是接 Neo4j，而是把 **轻量级知识图谱** 的完整链路做成可运行、可解释、可离线测试的演示。

## 2. 与 `knowledge-reasoning-agent` 的关系

| 维度 | knowledge-reasoning-agent | knowledge-graph-agent |
|---|---|---|
| 知识表示 | Markdown chunk | 实体 + 关系三元组 |
| 检索 | BM25 top-k | 实体链接 + 1-2 跳 BFS + 路径 |
| 证据形态 | chunk 原文 | 三元组 + 证据句 + 来源 |
| prompt | `<retrieved_knowledge>` | `<knowledge_graph>` |
| 推理引擎 | HarnessAgent | HarnessAgent |
| 页面 | 命中 chunk/分数 | 子图 SVG/关系列表/路径 |
| 端口 | 8892 | 8893 |

不复用上一模块的代码依赖（它是一个可启动应用，不是库）；复用相同的模块约定、REST/SSE 形态和测试策略。

## 3. 技术选择

| 决策 | 选择 | 理由 |
|---|---|---|
| 实体/关系抽取 | **LLM 抽取 + 规则兜底** | LLM 能处理自然语言长尾；规则保证无 key/失败时仍可离线演示 |
| 图存储 | **内存邻接表** | 满足演示与测试；不引入图数据库 |
| 图查询 | **实体链接 + 1-2 跳 BFS + 路径** | 能回答多跳问题，页面可画子图 |
| 最终推理 | **HarnessAgent** | 与上一模块一致，保留会话状态/记忆 |
| 抽取缓存 | `graph.json` + 语料 hash | 避免每次启动重复调用 LLM |
| 抽取模型 | 复用 DashScope `Model` bean（`qwen-plus`） | 不新增模型供应商 |

## 4. 目标与非目标

**目标**

1. 新模块 `knowledge-graph-agent`，端口 8893，可独立打包/启动。
2. 从 Markdown 语料抽取实体和关系；LLM 失败或无 key 时规则兜底。
3. 用内存邻接表建图，提供实体数/关系数/类型分布/度数等统计。
4. 查询：问题 → 实体链接 → 1-2 跳子图 + 路径；提供 `/api/graph/query` 调试。
5. 子图序列化为带编号的 `<knowledge_graph>` prompt，交给 HarnessAgent 回答，答案带 `[n]` 引用。
6. SSE 先发 `graph` 事件，再发 thought/action/observation/answer/result；静态页用 SVG 画子图。
7. 全部单测离线通过，不依赖 DashScope key。

**非目标**

- 不接 Neo4j/NebulaGraph/Cypher/SPARQL。
- 不做实体消歧训练、关系抽取模型训练、指代消解。
- 不做超过 `max-hops` 的任意深度推理。
- 不实现图编辑/可视化拖拽；SVG 只读。
- 实体链接失败时不回退到 BM25 文本 RAG（直接告诉模型“没有匹配实体”）。
- 不做鉴权/限流；默认只监听 `127.0.0.1`。

## 5. 架构

```
resources/knowledge/*.md（原 5 篇 + 4 篇事实型）
  │ CorpusLoader
  ▼
GraphExtractionService
  ├─ LlmGraphExtractor   （ReActAgent，maxIters=1，输出 JSON）
  └─ RuleGraphExtractor  （实体词典 + 关系事实/句式）
  │ ExtractionResult
  ▼
GraphBuilder（实体/关系去重、端点校验）
  ▼
GraphStore（Map<entityId, List<Relation>> outgoing/incoming）+ graph.json 缓存
  ▼
EntityLinker(question) → seeds
  ▼
GraphQueryService（1-2 跳 BFS + 路径）
  ▼
GraphPromptBuilder（实体/关系/路径 + [n]）
  ▼
HarnessAgent → 答案 + 图引用
  ▼
SSE: graph → start → thought/action/observation/answer → result → done
```

## 6. 数据模型

```java
record Entity(
    String id,            // 规范化名称，如 "保价服务"
    String name,          // 展示名
    String type,          // 服务/规则/事件/凭证/属性/对象/动作
    List<String> aliases, // 别名，如 ["保价"]
    List<String> sourceRefs
) {}

record Relation(
    String id,            // rel-1
    String subjectId,
    String predicate,     // 适用于/需要/包括/不支持/触发/导致/赔付/补偿
    String objectId,
    String evidence,      // 原文句子
    String sourceRef,     // knowledge/xxx.md#小节
    double confidence     // LLM: 0-1；规则: 1.0
) {}

record KnowledgeGraph(
    Map<String, Entity> entities,
    Map<String, List<Relation>> outgoing,
    Map<String, List<Relation>> incoming
) {}

record GraphQueryResult(
    List<EntityMatch> seeds,
    List<Entity> nodes,
    List<Relation> edges,
    List<GraphPath> paths,
    boolean truncated,
    int hops
) {}

record GraphPath(List<String> nodeIds, List<String> edgeIds) {}
```

## 7. 抽取设计

### 7.1 语料

保留上一模块的 5 篇电商规则，再补充 4 篇“事实型”文档，专门提供多跳关系：

- `price-claim-flow.md`：保价服务 → 高价值订单；丢件 → 保价赔付；保价赔付 → 购买凭证；未保价 → 运费 3 倍。
- `invoice-flow.md`：电子发票 → 抬头/税号；抬头错误 → 红冲；红冲 → 重开。
- `return-flow.md`：七天无理由 → 商品完好；七天无理由 → 不支持 定制商品/鲜活易腐；退货 → 退款；退款 → 1-3 工作日。
- `delivery-flow.md`：超时 → 补偿；异常件 → 查件；查件 → 丢件 → 保价赔付。

每篇包含自然语言段落，以及一个可选的 `## 关系事实` 区块：

```markdown
## 关系事实
- 保价服务 | 适用于 | 高价值订单 | 保价服务适用于声明价值超过 1000 元的订单。
- 丢件 | 触发 | 保价赔付 | 保价快件发生丢件或全损时，按声明价值赔付。
```

### 7.2 LLM 抽取

- 每篇文档一次调用（不是每个 chunk 一次），prompt 里带 `[来源: knowledge/file.md#小节]` 标记。
- 使用一个专用 `ReActAgent`（`maxIters=1`、无工具、system prompt 只要求输出 JSON）。
- 输出 schema：

```json
{
  "entities": [
    {"name": "保价服务", "type": "服务", "aliases": ["保价"]}
  ],
  "relations": [
    {"source": "保价服务", "relation": "适用于", "target": "高价值订单",
     "evidence": "保价服务适用于声明价值超过 1000 元的订单。",
     "sourceRef": "knowledge/price-guard.md#适用场景"}
  ]
}
```

- 校验：名称非空；关系端点能在实体表（含别名）中解析；`sourceRef` 属于该文档的小节；悬空关系丢弃；去掉 ```json 代码围栏。
- 单篇失败/超时/JSON 非法 → 该篇改用规则抽取，WARN 日志，不阻塞启动。

### 7.3 规则抽取（兜底）

- `EntityDictionary`：预置规范名、类型、别名（保价服务/保价、丢件、高价值订单、购买凭证、电子发票/发票、抬头、税号、七天无理由、退货、退款、配送时效、超时、异常件、查件、运单、轨迹、优惠券、运费险等）。
- 解析 `## 关系事实` 的 `- 主语 | 关系 | 宾语 | 证据` 行。
- 额外用少量句式规则补充自然语言段落：`X 适用于 Y`、`X 需要 Y`、`X 包括 Y`、`X 不支持 Y`、`X 触发 Y`、`X 导致 Y`、`X 按 Y 赔付`、`X 补偿 Y`。
- 只保留两端都能在词典中解析的关系；证据=原句，来源=chunk source。

### 7.4 合并与缓存

- 去重键：`(subjectId, predicate, objectId)`；合并 evidence/sourceRefs，保留较高 confidence。
- 缓存 `graph.json`：`{corpusHash, mode, extractedAt, entities, relations}`。
- 启动时 hash 与 mode 匹配则加载缓存；否则抽取并写回。
- `extraction-mode`：`auto`（有真实 key 用 LLM，否则规则）/ `llm` / `rule`。
- `POST /api/graph/rebuild` 强制重新抽取并更新缓存。

## 8. 图查询

### 8.1 实体链接

- 规范化名称/别名（小写、去空白/标点）。
- 构建 `normalizedAlias -> entityId` 索引。
- 在问题中做最长子串匹配；同一实体去重；按匹配长度、实体度数排序，取 top `max-seeds`。
- 没有命中的，用汉字 bigram 重叠做一次弱匹配（阈值 ≥1），仍无则返回空。

### 8.2 子图查询

- 从 seeds 出发，同时沿 outgoing/incoming 做 BFS，最多 `max-hops`（默认 2）。
- 限制 `max-nodes`（默认 30）、`max-edges`（默认 60），超出标记 `truncated`。
- 记录每个节点的父边，重建 seed→node 的路径；最多返回 `max-paths`（默认 10）条。
- 排序保证确定性：关系按 id、节点按 id。
- 没有 seed：返回空结果；prompt 写“未匹配到知识图谱实体”。

## 9. Prompt 与引用

system prompt 规定：只能依据 `<knowledge_graph>` 回答、用 `[n]` 标注关系来源、没有依据就说不知道。

user prompt：

```text
<knowledge_graph>
实体:
- 保价服务 (服务)
- 丢件 (事件)
- 高价值订单 (对象)

关系:
[1] 保价服务 --适用于--> 高价值订单 | 证据：保价服务适用于声明价值超过 1000 元的订单。 | 来源：knowledge/price-guard.md#适用场景
[2] 丢件 --触发--> 保价赔付 | 证据：保价快件发生丢件或全损时，按声明价值赔付。 | 来源：...

路径:
保价服务 -> 高价值订单
丢件 -> 保价赔付 -> 购买凭证
</knowledge_graph>

用户问题：保价丢件怎么赔？需要什么凭证？
```

- `GraphCitation{index, subject, predicate, object, evidence, source}` 与编号一一对应。
- 无匹配时：`（未匹配到知识图谱实体）`。
- 模型看不到图统计、节点 id、BFS 细节，只看到自然语言化的事实。

## 10. API / SSE

### 10.1 `POST /api/chat`

```json
// request
{"sessionId":"demo-1","userId":"alice","message":"保价丢件怎么赔？需要什么凭证？","maxHops":2}
// response
{
  "sessionId":"demo-1",
  "answer":"...[1]...",
  "citations":[{"index":1,"subject":"保价服务","predicate":"适用于","object":"高价值订单",
                "evidence":"...","source":"knowledge/price-guard.md#适用场景"}],
  "graph":{"seeds":[...],"nodes":[...],"edges":[...],"paths":[...],"truncated":false,"hops":2}
}
```

### 10.2 `POST /api/chat/stream`

| 事件 | payload | 说明 |
|---|---|---|
| `graph` | 同 response 的 `graph` | 先于模型调用下发 |
| `start` | `{sessionId}` | 运行开始 |
| `thought` | `{delta}` | 思维链增量 |
| `action` | `{tool}` | Harness 工具调用 |
| `observation` | `{tool, state}` | 工具状态 |
| `answer` | `{delta}` | 答案增量 |
| `result` | `{answer, citations}` | 最终答案 + 图引用 |
| `done` | `{}` | 结束 |
| `error` | `{message}` | 异常类型，不透传上游报文 |

### 10.3 图接口

- `GET /api/graph`：统计 + 节点/关系摘要（受 limit 限制）。
- `GET /api/graph/query?q=&maxHops=`：只做图查询，不调模型。
- `POST /api/graph/rebuild`：强制重新抽取，返回统计；本地演示用。
- `GET /`：静态页。

## 11. 配置

| 配置 | 默认 | 说明 |
|---|---|---|
| `knowledge-graph.corpus-location` | `classpath*:knowledge/*.md` | 语料 |
| `knowledge-graph.extraction-mode` | `auto` | auto/llm/rule |
| `knowledge-graph.graph-cache-file` | `./data/knowledge-graph/graph.json` | 图缓存 |
| `knowledge-graph.max-hops` | `2` | BFS 跳数 |
| `knowledge-graph.max-seeds` | `3` | 实体链接种子数 |
| `knowledge-graph.max-nodes` | `30` | 子图节点上限 |
| `knowledge-graph.max-edges` | `60` | 子图关系上限 |
| `knowledge-graph.max-paths` | `10` | 路径上限 |
| `knowledge-graph.extraction-timeout-seconds` | `60` | 单篇 LLM 抽取超时 |
| `knowledge-graph.workspace-dir` | `./data/knowledge-graph/workspace` | Harness 工作区 |
| `knowledge-graph.state-dir` | `./data/knowledge-graph/state` | 会话状态 |
| `knowledge-graph.max-iters` | `6` | Harness 推理迭代上限 |
| `knowledge-graph.sys-prompt` | 内置规则 | system prompt |

`server.port=8893`，`server.address=127.0.0.1`。API key 使用 `${DASHSCOPE_API_KEY:not-configured}`，启动 WARN 提示。

## 12. 页面

- 左栏：对话、Thought、Action、Observation、Answer、引用。
- 右栏：
  - 命中的种子实体；
  - 图统计（节点/关系/跳数/是否截断）；
  - SVG 子图：种子在中心，其他节点环形布局，边画线，节点标签；
  - 关系列表：`[n] 主语 --关系--> 宾语`、证据、来源；
  - 路径列表。
- 预设问题：
  - 保价丢件怎么赔？需要什么凭证？
  - 电子发票抬头写错了怎么重开？
  - 配送超时怎么补偿？
  - 哪些商品不支持七天无理由？

## 13. 测试与验收

**离线单测（不调用模型）**

- 规则抽取：词典/事实行/句式；证据与 sourceRef；悬空关系丢弃。
- LLM 抽取：mock `ReActAgent` 返回 JSON；非法 JSON/异常 → 规则兜底；调用次数。
- GraphBuilder/Store：实体/关系去重、双向邻接、统计。
- EntityLinker：精确/别名/最长匹配/无匹配/bigram 弱匹配。
- GraphQuery：1 跳、2 跳、路径、上限截断、无种子。
- GraphPromptBuilder：编号、证据、来源、无匹配文案、citations。
- Service：mock HarnessAgent；prompt 包含图事实；答案/citations/context 透传。
- Controller：`/api/chat`、`/api/graph/query`、`/api/graph`、400 校验。
- 应用上下文：`extraction-mode=rule`，无 key 启动；图非空；页面 marker。

**手工验收（需要真实 key）**

1. 启动后 `GET /api/graph` 能看到实体/关系统计。
2. `GET /api/graph/query?q=保价丢件` 返回 seeds、1-2 跳子图和路径。
3. `/api/chat/stream` 先发 `graph`，再发 `answer/result`；答案 `[n]` 对应关系来源。
4. 页面右侧能看到 SVG 子图、关系证据、路径。
5. `POST /api/graph/rebuild` 能切换/重跑抽取（LLM 或规则）。

## 14. 风险与边界

- **LLM 抽取不稳定**：同一文档两次抽取可能不同；用缓存、规则兜底、confidence 和人工可读的证据缓解。
- **规则抽取召回有限**：只覆盖词典和少量句式；事实型文档保证离线图可用。
- **实体链接歧义**：别名重叠时可能多选种子；限制 max-seeds 并展示命中依据。
- **多跳错误路径**：BFS 会带进无关邻居；用 max-hops/节点边上限和证据句约束，答案仍可能过度连接。
- **图 prompt 膨胀**：限制节点/关系/路径数量；超出标记 truncated。
- **无持久图数据库**：内存图 + graph.json 缓存；多副本需外部图存储。
- **引用不是形式化证明**：`[n]` 是文本约定；可在后续加引用校验。
- **无匹配不回退文本 RAG**：问题里没有已知实体时直接返回“未匹配”；这是刻意边界。
- **Secret hygiene**：不复制 `knowledge-reasoning-agent` 当前的明文 key；只使用环境变量占位。

## 15. 模块结构

```
knowledge-graph-agent/
├── pom.xml
├── README.md
├── src/main/java/com/example/knowledgegraph/
│   ├── KnowledgeGraphAgentApplication.java
│   ├── config/KnowledgeGraphProperties.java
│   ├── config/KnowledgeGraphConfiguration.java
│   ├── config/CredentialValidator.java
│   ├── corpus/MarkdownCorpusLoader.java
│   ├── graph/model/{Entity,Relation,KnowledgeGraph,EntityMatch,GraphPath,GraphQueryResult}.java
│   ├── graph/extract/{GraphExtractor,LlmGraphExtractor,RuleGraphExtractor,EntityDictionary,ExtractionResult,...}.java
│   ├── graph/store/{GraphBuilder,GraphStore}.java
│   ├── graph/query/{EntityLinker,GraphQueryService}.java
│   ├── graph/prompt/{GraphPromptBuilder,GraphPrompt,GraphCitation}.java
│   ├── reasoning/KnowledgeGraphReasoningService.java
│   └── web/{ChatController,GraphController,AgentEventSseMapper,dto/*}.java
├── src/main/resources/
│   ├── application.yml
│   ├── knowledge/*.md（9 篇）
│   └── static/index.html
└── src/test/java/...
```

根 `pom.xml` 增加 `<module>knowledge-graph-agent</module>`，根 `README.md` 增加 8893 行。

## 16. 实现与验证

实现落点：

- 语料：9 篇（原 5 篇 + 4 篇事实型），`MarkdownCorpusLoader` 保留每个 `##` 小节的完整文本；
- 抽取：`LlmGraphExtractor`（`ReActAgent`，maxIters=1，JSON schema）+ `RuleGraphExtractor`（实体词典 + `## 关系事实` + 谓词句式）；
- 缓存：`GraphExtractionService`，`corpusHash + mode` 命中则加载 `graph.json`，`POST /api/graph/rebuild` 强制重建；
- 图：`GraphBuilder` 去重/端点校验，`KnowledgeGraph` 内存邻接表（outgoing/incoming），`GraphStore` 支持热替换；
- 查询：`EntityLinker`（名称/别名最长匹配 + bigram 兜底）+ `GraphQueryService`（1-2 跳 BFS + 路径 + 上限）；
- 推理：`GraphPromptBuilder` 输出带编号三元组/证据/来源/路径，`KnowledgeGraphReasoningService` 交给 HarnessAgent；
- 展示：SSE 先发 `graph`，页面用 SVG 画子图、关系证据列表和路径。

实际结果（2026-12-01）：

- `mvn -pl knowledge-graph-agent test` → **81 tests，0 failures / 0 errors**；
- `mvn -q -pl knowledge-graph-agent -am -DskipTests package` → 成功；
- 无 key、`extraction-mode=rule` 启动：`/api/graph` 返回 **30 个实体 / 25 条关系**；
  `/api/graph/query?q=保价丢件&maxHops=2` 命中种子 `保价服务`、`丢件`，并扩展出声明价值、高价值订单、
  保价赔付、购买凭证等节点；`/` 页面正常返回。

已知边界（规则模式）：

- 规则抽取对自然语言句子的宾语可能取到最近的实体而非完整短语。例如
  “保价服务适用于声明价值超过 1000 元的订单”会得到 `保价服务 -> 声明价值`，而事实型文档中的
  `保价服务 | 适用于 | 高价值订单` 会补上更准确的关系；LLM 模式通常能抽到完整宾语。
- 实体链接是词典/别名级；同义词、指代消解、跨语言不在本实现范围。
- 内存图没有持久化图数据库；`graph.json` 只是抽取结果缓存，不是可查询的图存储。
