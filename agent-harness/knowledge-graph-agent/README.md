# knowledge-graph-agent — AgentScope 2.0 知识图谱 Agent

本模块回答：**如何从语料抽取实体/关系，用内存邻接表建图，查询子图后交给大模型推理？**

和 `knowledge-reasoning-agent` 的文本 RAG 不同，这里的知识表示是显式的三元组：

```text
Markdown 语料
  → 实体/关系抽取（LLM 优先，规则兜底）
  → 内存邻接表建图（graph.json 缓存）
  → 问题实体链接 + 1-2 跳 BFS + 路径
  → <knowledge_graph> 带编号事实进 prompt
  → HarnessAgent 回答 + [n] 图引用
  → SSE graph 事件 + 页面 SVG 子图
```

设计文档：[../docs/superpowers/specs/2026-12-01-knowledge-graph-agent-design.md](../docs/superpowers/specs/2026-12-01-knowledge-graph-agent-design.md)

## 快速开始

```bash
# 仓库根目录
mvn -q -pl knowledge-graph-agent -am -DskipTests package

# 有 key：auto 模式会优先用 LLM 抽取，结果缓存到 data/knowledge-graph/graph.json
DASHSCOPE_API_KEY=sk-xxx java -jar knowledge-graph-agent/target/knowledge-graph-agent-0.1.0-SNAPSHOT.jar
# LLM 抽取在后台执行：端口和页面先可用，抽取完成后自动热替换内存图

# 无 key / 只想看规则抽取：
java -jar knowledge-graph-agent/target/knowledge-graph-agent-0.1.0-SNAPSHOT.jar \
  --knowledge-graph.extraction-mode=rule

# 或
DASHSCOPE_API_KEY=sk-xxx mvn -pl knowledge-graph-agent spring-boot:run
```

打开 <http://127.0.0.1:8893/>。左栏是对话/推理事件，右栏是种子实体、图统计、SVG 子图、关系证据和路径。

启动时先用规则抽取同步建一份规则图（纯本地、毫秒级），因此页面与 `/api/graph` 在端口绑定后立即可用；
`llm`/`auto+key` 模式下完整抽取在后台线程执行，完成后热替换 `GraphStore`，不会阻塞启动。

无 key 时：规则抽取、`/api/graph`、`/api/graph/query`、页面都可用；`/api/chat/stream` 会因模型鉴权失败以 SSE `error` 结束。

## 端口与路径

| 项 | 默认值 |
|---|---|
| Web/API | `127.0.0.1:8893` |
| 语料 | `classpath*:knowledge/*.md`（5 篇规则 + 4 篇事实型） |
| 图缓存 | `./data/knowledge-graph/graph.json` |
| Harness 工作区 | `./data/knowledge-graph/workspace` |
| 会话状态 | `./data/knowledge-graph/state` |
| 模型 | `qwen-plus`（`KNOWLEDGE_GRAPH_MODEL` 可覆盖） |

## 抽取模式

| 模式 | 行为 |
|---|---|
| `auto`（默认） | 有真实 key 时等价 `llm`，否则 `rule` |
| `llm` | 每篇文档调用一次抽取器（`ReActAgent`，maxIters=1），失败/超时/非法 JSON 时该篇回退规则 |
| `rule` | 实体词典 + `## 关系事实` 行 + 谓词句式；完全离线 |

- 缓存键：`corpusHash + mode`；语料或模式变化会自动失效。
- `POST /api/graph/rebuild` 强制重新抽取并热替换内存图。
- LLM 抽取要求输出 JSON：`entities[{name,type,aliases}]`、`relations[{source,relation,target,evidence,sourceRef}]`；
  端点必须能解析、`sourceRef` 必须属于该文档小节，否则该关系丢弃。

## 图查询

- **实体链接**：规范化名称/别名做最长子串匹配；完全没命中时用汉字 bigram 弱匹配。
- **BFS**：从种子同时沿出边/入边扩展，默认最多 2 跳；节点/关系/路径都有上限（见配置），超限在响应的
  `truncated` 标记。
- **路径**：记录 BFS 的 parentNode/parentEdge，返回 seed → node 的路径。
- **无命中**：返回空子图，prompt 明确写“未匹配到知识图谱实体”，不调用图扩展。

## API

```bash
# 整图统计 + 全图（节点/关系）
curl -s http://127.0.0.1:8893/api/graph | jq '.stats'

# 只做图查询，不调模型
curl -s 'http://127.0.0.1:8893/api/graph/query?q=%E4%BF%9D%E4%BB%B7%E4%B8%A2%E4%BB%B6&maxHops=2' | jq

# 强制重建（有 key 时走 LLM 抽取；无 key 时规则）
curl -s -X POST http://127.0.0.1:8893/api/graph/rebuild | jq '.stats'

# 阻塞问答
curl -s -X POST http://127.0.0.1:8893/api/chat \
  -H 'Content-Type: application/json' \
  -d '{"sessionId":"smoke","userId":"alice","message":"保价丢件怎么赔？需要什么凭证？","maxHops":2}' | jq

# SSE：先 graph，再 thought/action/observation/answer/result
curl -N -X POST http://127.0.0.1:8893/api/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"sessionId":"smoke","message":"电子发票抬头写错了怎么重开？"}'
```

### SSE 事件

| 事件 | payload |
|---|---|
| `graph` | `{seedIds, nodes[], edges[], paths[], truncated, hops}` |
| `start` | `{sessionId}` |
| `thought` | `{delta}` |
| `action` | `{tool}` |
| `observation` | `{tool, state}` |
| `answer` | `{delta}` |
| `result` | `{answer, citations[]}` |
| `done` | `{}` |
| `error` | `{message}`（只给异常类名，不透传上游报文） |

`result.citations[n]` 对应 prompt 里的 `[n]`，字段为 `subject/predicate/object/evidence/source`。

## 配置

| 配置 | 默认 | 说明 |
|---|---|---|
| `knowledge-graph.corpus-location` | `classpath*:knowledge/*.md` | 语料；支持 `file:` |
| `knowledge-graph.extraction-mode` | `auto` | auto/llm/rule |
| `knowledge-graph.graph-cache-file` | `./data/knowledge-graph/graph.json` | 图缓存 |
| `knowledge-graph.max-hops` | `2` | BFS 默认跳数（接口最大 3） |
| `knowledge-graph.max-seeds` | `3` | 实体链接种子上限 |
| `knowledge-graph.max-nodes` | `30` | 子图节点上限 |
| `knowledge-graph.max-edges` | `60` | 子图关系上限 |
| `knowledge-graph.max-paths` | `10` | 路径上限 |
| `knowledge-graph.extraction-timeout-seconds` | `60` | 单篇 LLM 抽取超时 |
| `knowledge-graph.workspace-dir` | `./data/knowledge-graph/workspace` | Harness 工作区 |
| `knowledge-graph.state-dir` | `./data/knowledge-graph/state` | 会话状态 |
| `knowledge-graph.max-iters` | `6` | Harness 推理迭代上限 |
| `knowledge-graph.sys-prompt` | 内置规则 | system prompt |

## 测试与验证

```bash
# 全部离线单测（不调用模型）
mvn -pl knowledge-graph-agent test

# 编译 + 打包
mvn -q -pl knowledge-graph-agent -am -DskipTests package
```

离线实测（`extraction-mode=rule`）：图中 30 个实体、25 条关系；`/api/graph/query?q=保价丢件&maxHops=2`
命中种子 `保价服务`/`丢件`，扩展出声明价值、高价值订单、保价赔付、购买凭证等节点。

单测覆盖：语料加载、图构建/去重/悬空关系、规则抽取（事实行/句式/最长提及）、LLM 抽取 JSON/校验/兜底、
缓存 hash+mode 失效、实体链接（别名/最长匹配/bigram）、BFS/路径/上限、prompt 编号与引用、
HarnessAgent 服务（mock）、SSE 映射、controller 契约、应用上下文与静态页。

## 边界与后续

- **规则抽取是兜底**：只覆盖词典和少量句式；LLM 抽取更适合自然语言长尾，但结果不确定，需要缓存和人工可读证据。
- **实体链接是词典级**：别名重叠/同义词/指代消解不在本模块范围；可换 embedding 实体链接或 LLM 抽实体。
- **多跳会带进无关邻居**：BFS 只按拓扑扩展，不做路径相关性排序；依赖 max-hops/节点边上限和证据句约束。
- **无持久图数据库**：内存图 + `graph.json` 缓存；多副本需要 Neo4j/分布式图存储。
- **无匹配不回退文本 RAG**：问题中没有已知实体时直接返回“未匹配”，这是刻意边界。
- **引用不是形式化证明**：`[n]` 是文本约定；可在后续加引用 ID 校验。
- **Secret hygiene**：本模块只使用环境变量占位，不复制其它模块的明文 key。
