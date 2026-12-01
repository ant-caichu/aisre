# knowledge-reasoning-agent — Harness Agent 应用层知识推理（AgentScope Java 2.0.4）

本模块回答一个问题：**AgentScope 2.0 的 Harness Agent 怎么做知识推理？**

调研结论（详见 [设计文档](../docs/superpowers/specs/2026-11-30-knowledge-reasoning-agent-design.md)）：

- `HarnessAgent` 本身**没有** `.knowledge()` / `.ragMode()`。它的原生知识机制是把 `workspace/knowledge/KNOWLEDGE.md`
  和 `knowledge/` 下全部文件路径注入 system prompt，由模型用文件工具自行读取（file-based agentic retrieval）。
- 核心 `io.agentscope.core.rag` 的 `RAGMode` / `GenericRAGHook` 自 2.0.0 起已 `@Deprecated(forRemoval = true)`。
- v2 官方推荐**应用层 RAG**：应用先检索 top-k，自己拼带编号来源的 prompt，再交给 Agent。

本模块采用第三种，并保留 `HarnessAgent` 作为推理引擎：

```
Markdown 语料 → BM25 关键词检索 → 带编号来源的 prompt → HarnessAgent → SSE 答案 + 引用
```

页面右侧会展示本次命中的知识、BM25 分数、匹配词和来源，答案里的 `[1]`、`[2]` 可以对照回原文。

## 快速开始

```bash
# 仓库根目录
mvn -q -pl knowledge-reasoning-agent -am -DskipTests package

# 需要真实对话时注入 key（不要写进仓库）
DASHSCOPE_API_KEY=sk-xxx java -jar knowledge-reasoning-agent/target/knowledge-reasoning-agent-0.1.0-SNAPSHOT.jar
# 或
DASHSCOPE_API_KEY=sk-xxx mvn -pl knowledge-reasoning-agent spring-boot:run
```

打开 <http://127.0.0.1:8892/>。

不设置 key 时应用仍可启动：页面、`/api/knowledge`、`/api/retrieve` 可用；`/api/chat/stream`
会因模型鉴权失败以 SSE `error` 结束，`/api/chat` 会返回错误响应。启动日志会打一条 WARN 提示。

## 端口与路径

| 项 | 默认值 |
|---|---|
| Web/API | `127.0.0.1:8892` |
| 语料 | `classpath*:knowledge/*.md`（5 篇演示规则） |
| Harness 工作区 | `./data/knowledge-reasoning/workspace` |
| 会话状态 | `./data/knowledge-reasoning/state` |
| 模型 | `qwen-plus`（`KNOWLEDGE_MODEL` 可覆盖） |

## 架构

```
knowledge-reasoning-agent
├── knowledge/                          纯 Java 可复用库（无 Spring）
│   ├── loader/MarkdownKnowledgeLoader  front matter + ## 切块
│   ├── retrieval/Bm25KeywordRetriever  中文 bigram + BM25
│   └── prompt/RagPromptBuilder         编号来源 + 用户问题
├── reasoning/KnowledgeReasoningService 检索 → prompt → HarnessAgent
├── config/                             HarnessAgent / 语料 / 检索器装配
└── web/                                /api/chat*、/api/knowledge、/api/retrieve、静态页
```

`HarnessAgent` 只负责推理与会话状态；关闭了 shell / web / filesystem 工具，知识只能来自应用层检索。
`MemoryConfig.defaults()` 仍保留 `MEMORY.md` 能力，模型可能调用 `memory_search` 等工具，SSE 里会显示对应的
`action` / `observation`。

## API

### `POST /api/chat`

```bash
curl -s -X POST http://127.0.0.1:8892/api/chat \
  -H 'Content-Type: application/json' \
  -d '{"sessionId":"smoke","userId":"alice","message":"保价商品丢件怎么赔？","topK":3}' | jq
```

响应包含 `answer`、`citations`、`retrieval`（query/topK/hits，命中项带 score、matchedTerms、source、preview）。

### `POST /api/chat/stream`

```bash
curl -N -X POST http://127.0.0.1:8892/api/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"sessionId":"smoke","message":"电子发票抬头写错了能重开吗？"}'
```

| 事件 | payload | 说明 |
|---|---|---|
| `retrieval` | `{query, topK, hits[]}` | 先于模型调用下发，页面据此渲染“检索依据” |
| `start` | `{sessionId}` | 一次运行开始 |
| `thought` | `{delta}` | 模型思维链增量 |
| `action` | `{tool}` | Harness 内部工具调用 |
| `observation` | `{tool, state}` | 工具结果状态 |
| `answer` | `{delta}` | 最终答案增量 |
| `result` | `{answer, citations[]}` | 最终答案 + 来源 |
| `done` | `{}` | 正常结束 |
| `error` | `{message}` | 异常类型，不透传上游报文 |

### 只检索，不调模型

```bash
curl -s 'http://127.0.0.1:8892/api/retrieve?q=%E4%BF%9D%E4%BB%B7%E4%B8%A2%E4%BB%B6&topK=3' | jq
curl -s http://127.0.0.1:8892/api/knowledge | jq '.documents | length'
```

## 语料格式

`src/main/resources/knowledge/*.md`：

```markdown
---
id: price-guard
title: 保价与声明价值赔付规则
keywords: 保价, 赔付, 丢件, 声明价值
---
## 适用场景
保价服务适用于声明价值超过 1000 元的订单。

## 赔付标准
丢件按声明价值赔付，最高不超过声明价值本身。
```

每个 `##` 小节切一个 chunk；`source` 形如 `knowledge/price-guard.md#赔付标准`。
5 篇语料是演示数据，不代表真实平台规则。

## 配置

| 配置 | 默认 | 说明 |
|---|---|---|
| `knowledge-reasoning.corpus-location` | `classpath*:knowledge/*.md` | 支持 `file:` 指向外部语料 |
| `knowledge-reasoning.top-k` | `3` | 默认检索条数（接口最多 10） |
| `knowledge-reasoning.min-score` | `0.0` | BM25 分数下限 |
| `knowledge-reasoning.workspace-dir` | `./data/knowledge-reasoning/workspace` | Harness 工作区 |
| `knowledge-reasoning.state-dir` | `./data/knowledge-reasoning/state` | 会话状态 |
| `knowledge-reasoning.max-iters` | `6` | 推理迭代上限 |
| `knowledge-reasoning.sys-prompt` | 内置规则 | system prompt |

## 测试与验证

```bash
# 全部离线单测（不调用模型）
mvn -pl knowledge-reasoning-agent test

# 编译 + 打包
mvn -q -pl knowledge-reasoning-agent -am -DskipTests package

# 启动后手工验证
curl -s 'http://127.0.0.1:8892/api/retrieve?q=%E4%BF%9D%E4%BB%B7%E4%B8%A2%E4%BB%B6&topK=3' | jq
open http://127.0.0.1:8892/
```

单测覆盖：Markdown 加载、语料完整性、BM25 排序/并列/阈值、prompt 编号与无命中、HarnessAgent 服务装配、
SSE 映射、两个 controller、应用上下文与静态页。

## 边界与后续

- **词法检索**：中文 bigram + BM25 可解释、零外部依赖，但同义改写召回弱。真实场景可实现一个新的
  `Retriever` 换成 embedding + 向量库，prompt 和推理层不动。
- **不启用 Harness 原生知识**：本模块刻意不放 `workspace/knowledge/`，避免两种知识来源混在一起；
  原生路径见设计文档第 2.2 节。
- **单机状态**：`JsonFileAgentStateStore` 无多副本版本控制；多副本需换 Redis/MySQL 状态存储。
- **Jackson**：SSE 序列化用 fasterxml Jackson 2；Boot 4 自动装配的是 Jackson 3。
