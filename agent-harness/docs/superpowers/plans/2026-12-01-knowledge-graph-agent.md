# knowledge-graph-agent Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 新增 `knowledge-graph-agent` Maven 模块：从 Markdown 语料抽取实体/关系，用内存邻接表建图，查询 1-2 跳子图与路径，把子图序列化进 prompt 交给 HarnessAgent 推理。

**Architecture:** 应用层知识图谱：`MarkdownCorpusLoader` → `GraphExtractionService`（`LlmGraphExtractor` 主路径，失败/无 key 时 `RuleGraphExtractor` 兜底）→ `GraphBuilder` 去重并建 `KnowledgeGraph` 邻接表 → `EntityLinker` + `GraphQueryService` 做实体链接/BFS/路径 → `GraphPromptBuilder` 生成带编号三元组 → `HarnessAgent` 回答；SSE 先发 `graph` 再转发 Agent 事件，静态页用 SVG 画子图。

**Tech Stack:** Java 17、Spring Boot 4.0.1、AgentScope Java 2.0.4（agentscope-harness / dashscope starter）、fasterxml Jackson 2、JUnit 5 + AssertJ + Mockito + Reactor Test。

**Spec:** `docs/superpowers/specs/2026-12-01-knowledge-graph-agent-design.md`

## Global Constraints

- Java 17；Spring Boot 4.0.1；AgentScope 2.0.4（根 BOM 管理版本，不在子 pom 写版本）。
- 端口 `8893`，`server.address=127.0.0.1`。
- 图存储必须是**内存邻接表**；不引入图数据库/图库。
- 抽取模式：`auto`（有真实 key 用 LLM，否则规则）/ `llm` / `rule`；单篇 LLM 失败必须回退规则，启动不得失败。
- 图缓存 `graph.json`，键为 `corpusHash + mode`；`POST /api/graph/rebuild` 强制重建。
- API key 只从 `${DASHSCOPE_API_KEY:not-configured}` 注入；不复制任何明文 key。
- 所有单测离线；应用测试固定 `extraction-mode=rule`，不发起模型调用。
- 不自动 `git commit`；用户要求时才提交。
- 中文注释/文档，与仓库现有模块风格一致。
- 默认上限：`max-hops=2`、`max-seeds=3`、`max-nodes=30`、`max-edges=60`、`max-paths=10`。

## Review Focus

- LLM 抽取返回非法 JSON / 超时 / 抛异常时，单篇回退规则且启动继续；缓存命中不重复调模型。
- 问题中没有任何实体命中时，不调用图查询扩边，prompt 明确“未匹配到实体”，模型不能编造图事实。
- BFS 上限（节点/关系/路径）触发时 `truncated=true`，prompt 体积可控。
- 语料或抽取模式变化时缓存必须失效，不能返回旧图。
- SSE `graph` 事件必须先于模型调用；错误事件不透传上游异常 message/API key。
- 实体链接的别名重叠/最长匹配、种子数量上限。

---

### Task 1: 模块骨架与根工程接线

**Files:**
- Modify: `pom.xml`（根，`<modules>` 增加 `knowledge-graph-agent`）
- Modify: `README.md`（根，8893 行）
- Create: `knowledge-graph-agent/pom.xml`
- Create: `knowledge-graph-agent/src/main/java/com/example/knowledgegraph/KnowledgeGraphAgentApplication.java`
- Create: `knowledge-graph-agent/src/main/resources/application.yml`

**Interfaces:**
- Produce: 可启动的 Spring Boot 模块，base package `com.example.knowledgegraph`。

- [ ] **Step 1: 根 pom/README 接线**：在 `knowledge-reasoning-agent` 后加 `<module>knowledge-graph-agent</module>`；README 表加 `| knowledge-graph-agent | 8893 | 实体/关系抽取 + 内存邻接表图查询 + HarnessAgent 推理 |`。
- [ ] **Step 2: 子 pom**：parent `com.example:agent-harness:0.1.0-SNAPSHOT`；依赖 `spring-boot-starter-webflux`、`agentscope-harness`、`agentscope-spring-boot-starter`、`agentscope-dashscope-spring-boot-starter`、`jackson-databind`、test 依赖 `spring-boot-starter-test` / `reactor-test`；`spring-boot-maven-plugin`。
- [ ] **Step 3: Application + application.yml**：端口 8893、`127.0.0.1`、`agentscope.dashscope.api-key: ${DASHSCOPE_API_KEY:not-configured}`、`agentscope.agent.enabled=false`、`knowledge-graph.*` 默认值（见 Global Constraints）。
- [ ] **Step 4: 验证**：`mvn -q -pl knowledge-graph-agent -am -DskipTests package` → 成功。

### Task 2: 语料加载器与 9 篇语料

**Files:**
- Create: `.../corpus/CorpusSection.java`、`.../corpus/CorpusDocument.java`、`.../corpus/MarkdownCorpusLoader.java`
- Create: `src/main/resources/knowledge/*.md`（原 5 篇 + 4 篇事实型）
- Test: `src/test/java/.../corpus/MarkdownCorpusLoaderTest.java`

**Interfaces:**
- Produce:
  - `record CorpusSection(String section, String sourceRef, String text)`
  - `record CorpusDocument(String id, String source, String title, List<CorpusSection> sections)`
  - `MarkdownCorpusLoader.parse(String source, String markdown) -> CorpusDocument`
  - `MarkdownCorpusLoader.parseAll(Map<String,String> sources) -> List<CorpusDocument>`
- 规则：front matter `id/title/keywords`；每个 `##` 小节一个 `CorpusSection`，`sourceRef = "<source>#<section>"`；无 `##` 时 `section=正文`；空正文/缺 id/title/重复 id → `IllegalArgumentException`。

- [ ] **Step 1: 写失败测试** `parsesFrontMatterAndSections`：2 个 `##` → 2 个 section，`sourceRef` 正确；`rejectsMissingId`、`rejectsEmptyBody`、`parseAllRejectsDuplicateIds`。
- [ ] **Step 2: 运行** `mvn -pl knowledge-graph-agent test -Dtest=MarkdownCorpusLoaderTest` → 失败（类/方法不存在）。
- [ ] **Step 3: 实现 loader**（可参考 `knowledge-reasoning-agent` 的 `MarkdownKnowledgeLoader`，但这里保留整篇 section 文本，不切 chunk）。
- [ ] **Step 4: 新增语料**：
  - 复用 `price-guard/invoice/return/timeliness/tracking` 5 篇；
  - 新增 `price-claim-flow.md`、`invoice-flow.md`、`return-flow.md`、`delivery-flow.md`，每篇含自然语言段落 + `## 关系事实` 行：`- 主语 | 关系 | 宾语 | 证据`。
- [ ] **Step 5: 运行测试** → PASS。

### Task 3: 图模型、邻接表与构建器

**Files:**
- Create: `.../graph/model/Entity.java`、`Relation.java`、`KnowledgeGraph.java`
- Create: `.../graph/extract/ExtractedEntity.java`、`ExtractedRelation.java`、`ExtractionResult.java`
- Create: `.../graph/store/GraphBuilder.java`、`GraphStore.java`
- Test: `.../graph/store/GraphBuilderTest.java`

**Interfaces:**
- Produce:
  - `record Entity(String id, String name, String type, List<String> aliases, List<String> sourceRefs)`
  - `record Relation(String id, String subjectId, String predicate, String objectId, String evidence, String sourceRef, double confidence)`
  - `KnowledgeGraph`：`entities() / entity(id) / outgoing(id) / incoming(id) / relations() / entityCount() / relationCount() / degree(id) / typeCounts()`
  - `GraphBuilder.build(List<ExtractedEntity>, List<ExtractedRelation>) -> KnowledgeGraph`
  - `GraphStore`：`current() -> KnowledgeGraph`、`replace(KnowledgeGraph)`
- 规则：实体 id 用规范化名称；关系端点按名称/别名解析，悬空关系丢弃；`(subject,predicate,object)` 去重并合并 evidence/sourceRefs；关系 id 按排序后 `rel-1...` 稳定生成；邻接表双向可查。

- [ ] **Step 1: 写失败测试**：重复实体合并、重复关系合并、悬空关系丢弃、`outgoing/incoming` 双向、`degree/typeCounts`。
- [ ] **Step 2: 运行** → 失败。
- [ ] **Step 3: 实现 `Entity`/`Relation`（compact constructor `List.copyOf`）、`KnowledgeGraph`（不可变 Map/List）、`GraphBuilder`、`GraphStore`。**
- [ ] **Step 4: 运行** → PASS。

### Task 4: 实体词典与规则抽取器

**Files:**
- Create: `.../graph/extract/GraphExtractor.java`、`EntityDictionary.java`、`RuleGraphExtractor.java`
- Test: `.../graph/extract/EntityDictionaryTest.java`、`RuleGraphExtractorTest.java`

**Interfaces:**
- Produce:
  - `record ExtractedEntity(String name, String type, List<String> aliases)`
  - `record ExtractedRelation(String source, String relation, String target, String evidence, String sourceRef)`
  - `record ExtractionResult(List<ExtractedEntity> entities, List<ExtractedRelation> relations)`
  - `interface GraphExtractor { ExtractionResult extract(CorpusDocument document); }`
  - `EntityDictionary.defaults()`；`find(text)`、`findMentions(text)`（最长匹配）。
  - `RuleGraphExtractor(EntityDictionary).extract(doc)`：解析 `## 关系事实` 的 `- 主语 | 关系 | 宾语 | 证据` 行；对自然语言句子按谓词关键词（适用于/需要/包括/不支持/触发/导致/赔付/补偿/判定）取前后最近的实体提及。
- 词典至少覆盖：保价服务/保价、丢件、高价值订单、声明价值、购买凭证、未保价、电子发票/发票、抬头、税号、红冲、重开、七天无理由、退货、退款、优惠券、运费险、配送时效、超时、异常件、查件、运单、轨迹、订单、运费。

- [ ] **Step 1: 写失败测试**：`EntityDictionaryTest` 精确/别名/最长匹配；`RuleGraphExtractorTest` 事实行、句式、未知端点丢弃、evidence/sourceRef 正确。
- [ ] **Step 2: 运行** → 失败。
- [ ] **Step 3: 实现词典与规则抽取器**；同一结果内按 `(source,relation,target)` 去重。
- [ ] **Step 4: 运行** → PASS。

### Task 5: LLM 抽取、抽取服务与图缓存

**Files:**
- Create: `.../graph/extract/LlmGraphExtractor.java`、`ExtractionException.java`、`GraphCache.java`、`GraphBuildResult.java`、`GraphExtractionService.java`
- Create: `.../config/GraphExtractionConfiguration.java`（`ReActAgent` 抽取器 bean + Jackson 2 `ObjectMapper` bean）
- Test: `.../graph/extract/LlmGraphExtractorTest.java`、`GraphExtractionServiceTest.java`

**Interfaces:**
- Produce:
  - `LlmGraphExtractor(ReActAgent agent, ObjectMapper json, int timeoutSeconds).extract(doc)`
  - `record GraphCache(String corpusHash, String mode, String extractedAt, List<ExtractedEntity> entities, List<ExtractedRelation> relations)`
  - `record GraphBuildResult(KnowledgeGraph graph, String mode, Map<String,String> documentModes, boolean fromCache)`
  - `GraphExtractionService.load(List<CorpusDocument>, boolean forceRebuild) -> GraphBuildResult`
- LLM 抽取 prompt：每篇文档一次；带 `[来源: <sourceRef>]` 标记；要求只输出 entities/relations JSON；解析前去 ```json 围栏/首尾杂文本；校验端点与 sourceRef，悬空关系丢弃；失败抛 `ExtractionException`。
- `GraphExtractionService`：`auto` 用 LLM 仅当 key 非空且非 `not-configured`；单篇失败回退 `RuleGraphExtractor`；缓存 hash+mode 命中则直接加载；`forceRebuild` 忽略缓存；写缓存前创建目录。

- [ ] **Step 1: 写失败测试**：
  - `LlmGraphExtractorTest.parsesJsonFromCodeFence`：mock `ReActAgent.call(anyList(), any(RuntimeContext.class))` 返回 `Mono.just(new AssistantMessage(json))`；断言实体/关系/证据。
  - `LlmGraphExtractorTest.invalidJsonThrowsExtractionException`。
  - `GraphExtractionServiceTest`：fake LLM 抛异常 → 该篇 mode=rule；缓存命中不再调用 fake；hash/mode 变化后重新抽取。
- [ ] **Step 2: 运行** → 失败。
- [ ] **Step 3: 实现 extractor/service/cache；`ReActAgent` bean 用 `maxIters(1)`、无业务工具、sysPrompt 只输出 JSON。**
- [ ] **Step 4: 运行** → PASS。

### Task 6: 实体链接 + 图查询

**Files:**
- Create: `.../graph/model/EntityMatch.java`、`GraphPath.java`、`GraphQueryResult.java`
- Create: `.../graph/query/BigramTokenizer.java`、`EntityLinker.java`、`GraphQueryService.java`
- Test: `.../graph/query/EntityLinkerTest.java`、`GraphQueryServiceTest.java`

**Interfaces:**
- Produce:
  - `record EntityMatch(Entity entity, String matchedText, String method)`
  - `record GraphPath(List<String> nodeIds, List<String> edgeIds)`
  - `record GraphQueryResult(List<EntityMatch> seeds, List<Entity> nodes, List<Relation> edges, List<GraphPath> paths, boolean truncated, int hops)`
  - `EntityLinker(GraphStore).link(String question, int maxSeeds)`
  - `GraphQueryService(GraphStore, EntityLinker).query(String question, int maxHops, int maxSeeds, int maxNodes, int maxEdges, int maxPaths)`
- 链接：规范化名称/别名，问题内最长子串匹配，去重，按匹配长度/度数排序取 top seeds；无命中用汉字 bigram 弱匹配（共享 ≥1），仍无返回空。
- 查询：seeds 出发沿 outgoing+incoming BFS；记录 parentNode/parentEdge 重建路径；按 id 排序保证确定性；超限 `truncated=true`；无 seeds 返回空结果。

- [ ] **Step 1: 写失败测试**：精确/别名/最长匹配/多 seeds/无匹配；1 跳、2 跳、路径、节点/边/路径上限、无 seeds。
- [ ] **Step 2: 运行** → 失败。
- [ ] **Step 3: 实现 BigramTokenizer/EntityLinker/GraphQueryService。**
- [ ] **Step 4: 运行** → PASS。

### Task 7: Prompt、引用与推理服务

**Files:**
- Create: `.../graph/prompt/GraphCitation.java`、`GraphPrompt.java`、`GraphPromptBuilder.java`
- Create: `.../reasoning/PreparedGraphQuery.java`、`GraphAnswer.java`、`KnowledgeGraphReasoningService.java`
- Test: `.../graph/prompt/GraphPromptBuilderTest.java`、`.../reasoning/KnowledgeGraphReasoningServiceTest.java`

**Interfaces:**
- Produce:
  - `record GraphCitation(int index, String subject, String predicate, String object, String evidence, String source)`
  - `record GraphPrompt(String text, List<GraphCitation> citations)`
  - `GraphPromptBuilder.build(String question, GraphQueryResult result)`
  - `record PreparedGraphQuery(GraphQueryResult graph, GraphPrompt prompt, RuntimeContext context)`
  - `record GraphAnswer(String answer, List<GraphCitation> citations, GraphQueryResult graph)`
  - `KnowledgeGraphReasoningService.prepare(sessionId, userId, question, maxHops)` / `ask(PreparedGraphQuery)` / `stream(PreparedGraphQuery)`
- prompt：实体列表、`[n] 主语 --关系--> 宾语 | 证据 | 来源`、路径；无 seeds 写 `（未匹配到知识图谱实体）`；system prompt 只依据图事实、用 `[n]`。
- 服务：mock `HarnessAgent`，`call(List<Msg>, RuntimeContext)` / `streamEvents(List<Msg>, RuntimeContext)`；答案/citations/graph 返回。

- [ ] **Step 1: 写失败测试**：编号/证据/来源/路径/无匹配/citations；mock agent 断言 prompt 含图事实、context 透传、答案/citations 正确。
- [ ] **Step 2: 运行** → 失败。
- [ ] **Step 3: 实现 builder 与 service（可参考 `knowledge-reasoning-agent` 的 `KnowledgeReasoningService`）。**
- [ ] **Step 4: 运行** → PASS。

### Task 8: SSE 映射、Controller 与应用测试

**Files:**
- Create: `.../web/AgentEventSseMapper.java`、`ChatController.java`、`GraphController.java`、`.../web/dto/*`、`.../config/KnowledgeGraphProperties.java`、`KnowledgeGraphConfiguration.java`、`CredentialValidator.java`
- Test: `.../web/AgentEventSseMapperTest.java`、`ChatControllerTest.java`、`GraphControllerTest.java`、`KnowledgeGraphApplicationTest.java`

**Interfaces:**
- Produce:
  - `KnowledgeGraphProperties`（`knowledge-graph.*`，@DefaultValue 兜底）
  - `GraphView/GraphNodeView/GraphEdgeView/GraphPathView/GraphCitationView/ChatRequest/ChatResponse/GraphOverviewView`
  - `AgentEventSseMapper.graphEvent(GraphView)` + `map(AgentEvent)` + `errorEvent(Throwable)`
  - `ChatController`：`POST /api/chat`、`POST /api/chat/stream`
  - `GraphController`：`GET /api/graph`、`GET /api/graph/query`、`POST /api/graph/rebuild`
- 控制器校验：`message` 非空；`sessionId/userId` 匹配 `[A-Za-z0-9_-]{1,64}`；`maxHops` 夹到 1..3；`q` 非空。
- SSE：先 `graph`，再 `start/thought/action/observation/answer/result/done/error`；错误只透出异常类名。
- 应用测试：`@SpringBootTest(RANDOM_PORT)`、临时 cache/workspace/state、`extraction-mode=rule`；断言 `/api/graph` 有实体/关系、`/api/graph/query?q=保价丢件` 有 seeds/edges、`/` 页面 marker；不调模型。

- [ ] **Step 1: 写失败测试**：mapper 事件名/payload/error 不泄漏；ChatController 契约/400/stream 先 graph；GraphController 查询/统计/400；应用上下文 + 离线图。
- [ ] **Step 2: 运行** → 失败。
- [ ] **Step 3: 实现 DTO/Views、mapper、两个 controller、properties/config/credential validator、GraphStore bean 与启动建图。**
- [ ] **Step 4: 运行** `mvn -pl knowledge-graph-agent test` → PASS（离线）。

### Task 9: 静态页与 SVG 子图

**Files:**
- Create: `src/main/resources/static/index.html`
- Test: 在 `KnowledgeGraphApplicationTest` 增加 `servesGraphPage`

**Interfaces:**
- 页面：输入问题 + maxHops；`fetch POST /api/chat/stream` + `getReader()` 解析 SSE；左栏 Thought/Action/Observation/Answer/引用；右栏 seeds、统计、SVG 子图、关系证据列表、路径。
- SVG：种子节点居中，其他节点环形布局；边画线；节点标签用 `textContent`（禁止 innerHTML 拼接）。

- [ ] **Step 1: 写失败测试**：`GET /` 200，body 含 `知识图谱`、`/api/chat/stream`、`graph`。
- [ ] **Step 2: 运行** → 404/失败。
- [ ] **Step 3: 实现单文件页面**；预设问题：保价丢件/发票重开/配送超时/七天无理由。
- [ ] **Step 4: 运行** → PASS。

### Task 10: README、设计文档回填与最终验证

**Files:**
- Create: `knowledge-graph-agent/README.md`
- Modify: `docs/superpowers/specs/2026-12-01-knowledge-graph-agent-design.md`（状态/实现与验证）
- Modify: 根 `README.md`（若 Task 1 未完成则补）

- [ ] **Step 1: README**：快速开始、架构、抽取模式（auto/llm/rule）、API/SSE、图查询示例、配置表、离线/在线验证、边界（内存图/实体链接/多跳）。
- [ ] **Step 2: 回填 spec**：状态改为“已实现”，记录测试数量、启动实测、已知边界。
- [ ] **Step 3: 最终验证**：
  - `mvn -q -pl knowledge-graph-agent -am -DskipTests package`
  - `mvn -pl knowledge-graph-agent test`
  - 无 key 启动：`/api/graph` 有图、`/api/graph/query?q=保价丢件` 有 seeds、`/` 有页面。
- [ ] **Step 4: 自查**：无明文 key、无自动 commit、根 README/pom 已更新。

## 验收标准

1. 模块加入 reactor 后可单独打包/启动，端口 8893，默认只监听 127.0.0.1。
2. 无 key 时按规则抽取建图，`/api/graph` 返回实体/关系统计，`/api/graph/query` 返回 seeds/nodes/edges/paths。
3. 有 key 时 `POST /api/graph/rebuild` 可走 LLM 抽取；失败单篇回退规则，启动不失败。
4. `/api/chat/stream` 先发 `graph`，再发 `answer/result`；`result` 的 citations 与图关系编号对应。
5. 页面右侧显示 SVG 子图、关系证据、路径；无命中显示“未匹配到实体”。
6. 全部单测离线通过，仓库不新增明文 API key。
