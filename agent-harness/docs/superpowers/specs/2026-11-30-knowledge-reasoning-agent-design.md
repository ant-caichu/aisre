# AgentScope Java 2.0 Harness Agent 知识推理 — 调研与示例设计

**日期：** 2026-11-30
**状态：** 已实现（`knowledge-reasoning-agent` 模块）
**版本：** AgentScope Java 2.0.4 / Spring Boot 4.0.1 / Java 17

## 1. 问题

仓库里的 agent 模块大多演示“工具调用”“多智能体”“长任务”“沙箱”等能力，知识来源要么是静态常量，要么是关键词工具。本文回答：

> AgentScope Java 2.0 的 Harness Agent 如何做知识推理？知识从哪里来、怎么被检索、怎么进入推理循环、怎么让答案可追溯？

目标不是接一个向量数据库，而是把 AgentScope 2.0.4 提供的机制讲清楚，并用一个可运行模块演示其中推荐的一条路径。

## 2. 调研结论

### 2.1 HarnessAgent 是什么

`io.agentscope.harness.agent.HarnessAgent` **不是新的推理内核**，而是包在 `ReActAgent` 外的工程层：实现 `Agent` 接口，内部持有并委托给一个 `ReActAgent`（`getDelegate()`）。它补的是 workspace、状态持久化、上下文压缩、长期记忆、Plan Mode、子代理、技能、沙箱等“围绕推理循环”的能力。

`HarnessAgent.Builder` 在 2.0.4 暴露的是：

```text
name / description / sysPrompt / model / toolkit / maxIters
workspace(Path|String) / stateStore / memory(MemoryConfig) / compaction(...)
middleware(...) / enablePlanMode() / enableTaskList()
disableShellTool() / disableWebTools() / disableFilesystemTools()
disableWorkspaceContext() / disableMemoryTools() / disableMemoryHooks()
```

**没有** `.knowledge(Knowledge)`、`.ragMode(RAGMode)`、`.retrieveConfig(...)`。知识推理要么走 Harness 自己的工作区知识机制，要么由应用层把检索结果拼进 prompt / 注册成工具。

### 2.2 机制 A：Harness 原生工作区知识（file-based agentic retrieval）

2.0.4 的 HarnessAgent 用**文件 + 提示词**实现知识推理：

- 工作区布局：
  - `workspace/knowledge/KNOWLEDGE.md`：人工维护的知识索引/摘要；
  - `workspace/knowledge/**`：任意详细知识文件。
- `WorkspaceConstants` 固定了目录名：`KNOWLEDGE_DIR = "knowledge"`、`KNOWLEDGE_MD = "KNOWLEDGE.md"`。
- `WorkspaceManager` 提供 `readKnowledgeMd(RuntimeContext)`、`listKnowledgeFiles(RuntimeContext)`、`getKnowledgeDir()`。
- `WorkspaceContextMiddleware` 在**每次推理前**把以下内容追加进 system prompt：
  - `<agents_context>`：`AGENTS.md` 全文；
  - `<memory_context>`：`MEMORY.md`（按 token 预算截断）；
  - `<domain_knowledge_context>`：`knowledge/KNOWLEDGE.md` 全文 **加上 `knowledge/` 下全部文件路径清单**。
- 框架注入的 `DOMAIN_KNOWLEDGE_GUIDANCE` 明确告诉模型：`knowledge/` 是事实来源，需要规格、流程、schema 时去读这些文件。
- 检索工具不是向量检索，而是普通文件工具：`read_file`、`grep_files`、`glob_files`、`list_files`（`FilesystemTool`）。

这等价于 **agentic / file-based knowledge reasoning**：prompt 里有索引，模型自己决定打开哪个文件、grep 什么关键词。优点是零索引成本、知识更新即文件更新、来源天然可追溯；缺点是知识量大时靠模型逐次读取，延迟和上下文成本高，且没有显式的相似度排序。

> 注意：这条路径只对 `HarnessAgent` 生效。裸 `ReActAgent` 没有 workspace，也没有这套注入。

### 2.3 机制 B：应用层 RAG（v2 官方推荐）

AgentScope v2 把检索放回应用层。官方示例 `ApplicationLayerRagExample`（2.0.3 起）把流程拆成三步：

1. 应用检索与问题相关的文档；
2. 应用自己构造包含检索上下文的 prompt；
3. 把 prompt 交给普通 `ReActAgent` / `HarnessAgent`。

示例注释写得很直接：

> “AgentScope v2 keeps retrieval in the application layer.”

应用层 RAG 的关键收益：

- 检索算法、语料切块、重排、引用编号都在应用侧，可测试、可替换；
- 不依赖已弃用的 `io.agentscope.core.rag` 兼容层；
- 答案里的 `[1]`、`[2]` 与检索结果一一对应，产品侧可以渲染来源；
- 需要语义检索时，只替换 `Retriever`，推理层不动。

### 2.4 机制 C：核心 `io.agentscope.core.rag`（已弃用）

2.0.4 仍保留一套兼容 API：

- `io.agentscope.core.rag.Knowledge`：`addDocuments` / `retrieve`；
- `RAGMode`：`GENERIC`（Hook 自动检索注入）、`AGENTIC`（注册 `retrieve_knowledge` 工具）、`NONE`；
- `GenericRAGHook`、`KnowledgeRetrievalTools`；
- `ReActAgent.Builder.knowledge(...) / ragMode(...) / retrieveConfig(...)`。

但 `RAGMode` 以及 `ReActAgent.Builder` 上这几个方法都标注了：

```java
@Deprecated(forRemoval = true, since = "2.0.0")
```

即 2.0.4 能用，但属于迁移期兼容层。`agentscope-extensions-rag-simple` 里的 `SimpleKnowledge`（`EmbeddingModel` + `VDBStoreBase`）也在这套体系下。新代码不应以它为主线。

### 2.5 三条机制对比

| 维度 | A. Harness 工作区知识 | B. 应用层 RAG（本模块） | C. 核心 `core.rag` |
|---|---|---|---|
| 检索入口 | 模型读 `knowledge/` 文件 | 应用 `Retriever.retrieve()` | `GenericRAGHook` 或 `retrieve_knowledge` 工具 |
| 排序/打分 | 无显式相似度，模型自行判断 | 应用自定义（本模块 BM25） | 由 `Knowledge` 实现决定 |
| 需要 embedding/向量库 | 否 | 否（可替换成向量） | 可选（`SimpleKnowledge` 需要） |
| 知识更新 | 改文件即生效 | 重新加载语料 | 重建索引/知识库 |
| 来源可追溯 | 文件路径 | 应用生成的编号 + 文件路径 | 取决于实现 |
| 2.0.4 状态 | HarnessAgent 当前机制 | v2 官方推荐 | `@Deprecated(forRemoval)` |
| 适用 | 大量文档、允许模型多步读取 | 需要可控 top-k、引用、可测试 | 迁移期兼容 |

### 2.6 选型

本模块选择 **B. 应用层 RAG**，推理引擎用 **HarnessAgent**：

- 检索算法、语料、prompt、引用全部在应用侧，便于单测和替换；
- 不碰已弃用的 `ReActAgent.knowledge()/ragMode()`；
- 保留 HarnessAgent 的会话状态、`MEMORY.md`、工作区能力，演示“知识推理 + Harness 工程层”的组合；
- 不创建 `workspace/knowledge/`，避免与 Harness 原生注入混在一起；机制 A 作为对照写进文档。

## 3. 目标与非目标

**目标**

1. 新增 `knowledge-reasoning-agent` 模块，端口 8892，可独立打包/启动。
2. 提供可复用的纯 Java 检索库：Markdown 语料加载、chunk 切分、BM25 关键词检索、带来源 prompt 构造。
3. 演示应用：应用层检索 → prompt → `HarnessAgent` 推理；REST + SSE + 静态页。
4. 页面和 API 都能看到：命中了哪些知识、分数、匹配词、答案引用了哪些来源。
5. 全部离线单测通过，不依赖 DashScope key。

**非目标**

- 不实现 Harness 原生 `workspace/knowledge/` 机制（只在文档中对照）。
- 不引入 embedding、向量库、`agentscope-extensions-rag-simple`。
- 不做多轮查询改写、重排、权限、鉴权、多租户。
- 不改其它 agent 模块的行为。

## 4. 架构

```
resources/knowledge/*.md
  │  MarkdownKnowledgeLoader（front matter + ## 切块）
  ▼
List<KnowledgeChunk>
  │  Bm25KeywordRetriever（中文 bigram + BM25 索引）
  ▼
RetrievalHit(score, matchedTerms)
  │  RagPromptBuilder（编号来源 + 用户问题）
  ▼
HarnessAgent.streamEvents(UserMessage(prompt), RuntimeContext(userId, sessionId))
  │  DashScopeChatModel
  ▼
SSE: retrieval → start → thought/action/observation/answer → result → done
```

包边界：

- `com.example.knowledgereasoning.knowledge`：纯 Java 库（loader / retriever / prompt），不依赖 Spring；
- `com.example.knowledgereasoning.config|reasoning|web`：Spring Boot 演示层。

装配要点：

- `HarnessAgent.builder()` 设置 workspace、`JsonFileAgentStateStore`、`MemoryConfig.defaults()`、`maxIters`；
- 关闭 shell / web / filesystem 工具，防止模型绕过应用层检索直接翻工作区；
- DashScope model 由 `agentscope-dashscope-spring-boot-starter` 自动装配；
- `agentscope.agent.enabled=false`，由模块手工装配 agent；
- API key 只从 `DASHSCOPE_API_KEY` 注入，yml 用 `not-configured` 占位，启动时 WARN。

## 5. 检索设计

### 5.1 语料格式

`src/main/resources/knowledge/*.md`，文件头 front matter：

```markdown
---
id: price-guard
title: 保价与声明价值赔付规则
keywords: 保价, 赔付, 丢件, 声明价值
---
## 适用场景
保价服务适用于声明价值超过 1000 元的订单……

## 赔付标准
丢件按声明价值赔付，最高不超过……
```

演示复用 eval-agent 的电商平台规则域，扩成 5 篇：保价赔付、电子发票、七天无理由、配送时效、运单轨迹。语料是演示数据，不代表真实平台规则。

### 5.2 切块

- 每个 `##` 小节切为一个 `KnowledgeChunk`：
  - `chunkId = "<docId>#<sectionIndex>"`（1 起）；
  - `section` = 小节标题；
  - `source = "knowledge/<file>.md#<section>"`；
  - `keywords` 来自 front matter。
- 无 `##` 时整篇作为一个 `section=正文` 的 chunk；空小节跳过。
- 重复 `id`、缺 `id/title`、整篇为空 → `IllegalArgumentException`，启动期 fail-fast。

### 5.3 分词与 BM25

中文没有空格，引入分词器又会让演示依赖变重。这里用**汉字二元组（bigram）+ ASCII 单词**：

- CJK 连续片段取相邻字符 bigram；长度为 1 的片段取 unigram；
- ASCII 字母数字转小写，长度 ≥2 才保留；
- 索引文本 = 标题×2 + 小节名×2 + keywords×2 + 正文，让标题/关键词获得更高权重；
- BM25：`k1=1.2`、`b=0.75`，
  - `idf = ln(1 + (N - df + 0.5) / (df + 0.5))`
  - `score = Σ idf * tf*(k1+1) / (tf + k1*(1 - b + b*dl/avgdl))`
- 只保留 `score > 0 && score >= minScore`；按 score 降序、`chunkId` 升序，保证结果确定；
- `topK <= 0` 返回空；`matchedTerms` 是按 idf 降序、最多 8 个的查询 token。

### 5.4 命中解释

`RetrievalHit` 返回 `score` 和 `matchedTerms`，`/api/retrieve` 与页面直接展示，回答“为什么这条知识被选中”。这是词法检索相对向量检索的一个教学优势：可解释。

## 6. Prompt 与引用

system prompt（可配置）规定：

- 只能依据 `<retrieved_knowledge>` 回答；
- 上下文不足时明确说“知识库中没有相关规定”，不要编造；
- 在相关句子后用 `[1]`、`[2]` 标注来源编号；
- 用中文、简洁回答。

user prompt 由 `RagPromptBuilder` 生成：

```text
<retrieved_knowledge>
[1] 来源：knowledge/price-guard.md#赔付标准（标题：保价与声明价值赔付规则；小节：赔付标准）
丢件按声明价值赔付……

[2] ...
</retrieved_knowledge>

用户问题：保价商品丢件怎么赔？
```

无命中时写 `（未检索到相关知识）`，不生成假来源。`Citation{index, source, title, section}` 与编号一一对应，随 `/api/chat` 响应和 SSE `result` 返回。

## 7. API / SSE 契约

### 7.1 `POST /api/chat`

```json
// request
{"sessionId":"demo-1","userId":"alice","message":"保价丢件怎么赔？","topK":3}
// response
{
  "sessionId": "demo-1",
  "answer": "……[1]……",
  "citations": [
    {"index":1,"source":"knowledge/price-guard.md#赔付标准",
     "title":"保价与声明价值赔付规则","section":"赔付标准"}
  ],
  "retrieval": {
    "query":"保价丢件怎么赔？","topK":3,
    "hits":[{
      "rank":1,"chunkId":"price-guard#2","docId":"price-guard",
      "title":"保价与声明价值赔付规则","section":"赔付标准",
      "source":"knowledge/price-guard.md#赔付标准",
      "score":3.42,"matchedTerms":["保价","丢件"],"preview":"……"
    }]
  }
}
```

`sessionId` 缺省时服务端生成 UUID；格式 `[A-Za-z0-9_-]{1,64}`。`userId` 缺省 `demo-user`，同样校验。`message` 为空返回 400。

### 7.2 `POST /api/chat/stream`

SSE 事件名：

| 事件 | payload | 说明 |
|---|---|---|
| `retrieval` | 同 response 的 `retrieval` | 先于模型调用下发 |
| `start` | `{sessionId}` | 一次运行开始 |
| `thought` | `{delta}` | 模型思维链增量（开启 thinking 时） |
| `action` | `{tool}` | Harness 内部工具调用（只透出工具名） |
| `observation` | `{tool, state}` | 工具结果状态（不透出结果正文） |
| `answer` | `{delta}` | 最终答案增量 |
| `result` | `{answer, citations}` | 最终答案 + 来源 |
| `done` | `{}` | 正常结束 |
| `error` | `{message}` | 异常类型，不透传上游报文 |

工具入参/结果正文不逐段透传：Harness 的 memory/session 工具结果可能包含 `MEMORY.md` 内容，
演示页面只需要“调用了什么工具”的可见性；需要完整 trace 时在 `AgentEventSseMapper` 里扩展
`TOOL_CALL_DELTA` / `TOOL_RESULT_TEXT_DELTA` 的缓冲与截断。

### 7.3 其它端点

- `GET /api/knowledge`：按文档分组的 chunk 摘要（docId/title/keywords/source/sections）。
- `GET /api/retrieve?q=&topK=`：只做检索，不调模型。
- `GET /`：静态聊天页。

## 8. 配置

| 配置 | 默认 | 说明 |
|---|---|---|
| `knowledge-reasoning.corpus-location` | `classpath*:knowledge/*.md` | 语料资源；支持 `file:` |
| `knowledge-reasoning.top-k` | `3` | 默认检索条数 |
| `knowledge-reasoning.min-score` | `0.0` | BM25 分数下限 |
| `knowledge-reasoning.workspace-dir` | `./data/knowledge-reasoning/workspace` | Harness 工作区 |
| `knowledge-reasoning.state-dir` | `./data/knowledge-reasoning/state` | 会话状态落盘 |
| `knowledge-reasoning.max-iters` | `6` | 推理迭代上限 |
| `knowledge-reasoning.sys-prompt` | 内置规则 | system prompt |

`server.port=8892`，`server.address=127.0.0.1`（带 key 的 demo 不暴露到局域网）。

## 9. 验收

1. `mvn -q -pl knowledge-reasoning-agent -am -DskipTests package` 通过。
2. `mvn -pl knowledge-reasoning-agent test` 全绿，且不发起模型调用。
3. `/api/retrieve?q=保价丢件&topK=3` 把保价文档排第一，返回 score 与 matchedTerms。
4. `/api/chat/stream` 先发 `retrieval`，再发 `answer` 增量，最后 `result` 带 citations。
5. 无命中问题时 prompt 含“未检索到相关知识”，答案不编造来源。
6. `/` 页面可提问，并展示命中知识、分数、匹配词、引用来源。

## 10. 风险与边界

- **词法检索的召回**：bigram 对常见规则问法有效，但同义改写、跨语言问法召回弱。真实场景可把 `Retriever` 换成 embedding + 向量库，prompt/推理层不变。
- **无 key 行为**：占位 key 只保证应用启动和检索/页面可用；`/api/chat/stream` 以 SSE `error` 结束，
  `/api/chat` 返回错误响应。README 明确要求 `DASHSCOPE_API_KEY`。
- **Harness 记忆副作用**：`MemoryConfig.defaults()` 会维护 `MEMORY.md`，模型可能调用 `memory_search` 等工具，SSE 里能看到对应的 `action/observation`；这不影响应用层检索。
- **Harness 原生知识路径**：若要使用 `workspace/knowledge/`，需要在工作区放 `KNOWLEDGE.md` 和文件，并保留 filesystem 工具；本模块刻意不启用，以免两种知识来源混在一起。
- **单机状态**：`JsonFileAgentStateStore` 单机、无多副本版本控制；多副本部署需换 Redis/MySQL 状态存储。
- **Jackson 版本**：SSE 序列化显式使用 fasterxml Jackson 2；Boot 4 自动装配的是 Jackson 3，两者并存。
- **语料性质**：5 篇规则是演示语料，不是真实业务规则。

## 11. 来源

- AgentScope Java RAG 概览：<https://java.agentscope.io/v2/en/integration/rag/overview>
- AgentScope Java RAG Simple：<https://java.agentscope.io/v2/en/integration/rag/simple>
- Harness 架构：<https://java.agentscope.io/v2/en/docs/harness/architecture>
- Harness Workspace：<https://java.agentscope.io/v2/en/docs/harness/workspace>
- Harness Memory：<https://java.agentscope.io/v2/en/docs/harness/memory>
- 官方应用层 RAG 示例：
  `agentscope-examples/documentation/src/main/java/io/agentscope/examples/documentation2/rag/ApplicationLayerRagExample.java`
  （PR #2794）
- 本地 2.0.4 代码证据：
  - `io.agentscope.harness.agent.workspace.WorkspaceConstants`
  - `io.agentscope.harness.agent.middleware.WorkspaceContextMiddleware`
  - `io.agentscope.harness.agent.workspace.WorkspaceManager`
  - `io.agentscope.harness.agent.HarnessAgent$Builder`
  - `io.agentscope.core.rag.RAGMode`
  - `io.agentscope.core.ReActAgent$Builder#configureRAG`

## 12. 实现与验证

实现落点：

- 纯 Java 库：`knowledge/loader`、`knowledge/retrieval`、`knowledge/prompt`；
- 演示层：`reasoning/KnowledgeReasoningService`、`config/*`、`web/*`（SSE mapper 放在 `web` 包，
  因为它依赖 web DTO）；
- 语料：`src/main/resources/knowledge/*.md`（5 篇，共 15 个 chunk）；
- 页面：`src/main/resources/static/index.html`。

离线验证（不依赖 DashScope）：

```bash
mvn -q -pl knowledge-reasoning-agent -am -DskipTests package
mvn -pl knowledge-reasoning-agent test
```

测试覆盖：Markdown front matter/切块/校验、classpath 语料完整性、BM25 排序与并列/阈值/匹配词、
prompt 编号与无命中文案、HarnessAgent 服务装配（mock agent，断言 prompt 与 RuntimeContext）、
SSE 事件映射、两个 controller 契约、`@SpringBootTest` 上下文与静态页。

实际结果（2026-11-30）：

- `mvn -pl knowledge-reasoning-agent test` → 54 tests，0 failures / 0 errors；
- `mvn -q -pl knowledge-reasoning-agent -am -DskipTests package` → 成功；
- 无 key 启动后 `/api/knowledge` 返回 5 篇文档，`/api/retrieve?q=保价丢件` 的第一条为
  `price-guard`（score 4.10，matchedTerms 含“保价/丢件”），`/` 返回页面。

手工验证（需要真实 key）：

```bash
DASHSCOPE_API_KEY=... mvn -pl knowledge-reasoning-agent spring-boot:run
curl -s 'http://127.0.0.1:8892/api/retrieve?q=%E4%BF%9D%E4%BB%B7%E4%B8%A2%E4%BB%B6&topK=3' | jq
curl -N -X POST http://127.0.0.1:8892/api/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"sessionId":"smoke","message":"保价商品丢件怎么赔？"}'
```

预期：SSE 先出现 `retrieval`，再出现 `answer`/`result`；`/api/retrieve` 对“保价丢件”把
`price-guard` 排第一。
