# agent-harness

基于 [AgentScope Java 2.0](https://github.com/agentscope-ai/agentscope-java) 的 agent 模块集(Maven 多模块)。

根 pom 统一收敛版本: Spring Boot 4.0.1 · AgentScope 2.0.4 (BOM) · Java 17 · Jackson 2.20.1。
新增模块 = 建子目录 + 子 pom 挂 `<parent>com.example:agent-harness</parent>` + 在这里加一行 `<module>`。

## 模块

| 模块 | 端口 | 说明 |
|---|---|---|
| [react-agent](react-agent/README.md) | 8881 | ReAct agent: 边想边做, SSE 直播 Thought→Action→Observation 循环, 持续对话 |
| [plact-agent](plact-agent/README.md) | 8882 | Plan-and-Execute: 先谋后动, 计划人工批准/修订/拒绝, 两层事件流(计划层+步内循环) |
| [multi-agent](multi-agent/README.md) | 8883 | Multi-Agent 协作: 协调者派发检索/写作/审查三个子代理(SubAgentTool), 四泳道直播 + HTML 报告交付 |
| [skill-agent](skill-agent/README.md) | 8884 | Agent Skill 托管: 从本地 Nacos 3 下载技能(官方 nacos-skill 扩展), load_skill 激活可见, 控制台改技能热更生效 |
| [eval-agent](eval-agent/README.md) | 8885 | Agent + OpenTelemetry: 内建 OtelTracingMiddleware 采集 GenAI span, OTLP 导出与控制台 span 摘要 |
| [long-task-agent](long-task-agent/README.md) | 8888 | 长耗时任务质量保障: HarnessAgent 状态持久化/压缩/记忆/Plan Mode/HITL/重启续跑 + 慢工具幂等 checkpoint |
| [a2a-server-agent](a2a-server-agent/README.md) | 8886 | A2A 服务端: ReActAgent "order-specialist" 暴露 agent-card 与 JSON-RPC, 打印 invoke_agent/chat/execute_tool span |
| [a2a-client-agent](a2a-client-agent/README.md) | 8887 | A2A 客户端: 纯转发代理, 通过 well-known 卡片调用 8886, 用 W3C traceparent 跨进程串联 trace |
| [sandbox-agent](sandbox-agent/README.md) | 8889 | Code Agent 沙箱化: HarnessAgent 的文件/Shell 工具全部落到 OpenSandbox 远端容器, 每轮 tar 快照恢复 /workspace; 附可行性评估与实测数据 |
| [tools-agent](tools-agent/README.md) | 8890 | MCP Tools 调用权限控制: 自带 MCP server(8891), readOnly 注解/MCP 自检/deny-ask-allow 规则/5 种 PermissionMode/HITL 审批 |
| [knowledge-reasoning-agent](knowledge-reasoning-agent/README.md) | 8892 | 应用层 RAG 知识推理: Markdown 语料 BM25 检索 → 带来源 prompt → HarnessAgent, SSE 展示命中知识与引用 |
| [knowledge-graph-agent](knowledge-graph-agent/README.md) | 8893 | 知识图谱: 实体/关系抽取 → 内存邻接表 → 实体链接 + 1-2 跳子图/路径 → HarnessAgent, SSE + SVG 子图 |

`sandbox-agent` 需要一个运行中的 OpenSandbox server（默认 `127.0.0.1:8091`），
启动方式与实测结论见 [sandbox-agent/README.md](sandbox-agent/README.md)。
它的 `backend=local` 只是无隔离对照模式，不要对公网开放。

`a2a-server-agent` 与 `a2a-client-agent` 需成对启动：先起 8886 服务端，再起 8887 客户端。
两者控制台会输出同一条 trace 的 span，可直接对照 `trace/span/parent`。
服务端默认把 AgentCard 注册到本地 Nacos 3（需放通 8848 与 gRPC 9848），
客户端默认从 Nacos 发现；Nacos 不可用时会回退到 well-known。
其余模块各自独立。设计文档在 [docs/superpowers/specs/](docs/superpowers/specs/)。

## Docker 运行（a2a 双 agent）

仓库根目录的 `Dockerfile` 用多阶段构建，镜像内完成 Maven 打包，
宿主机不需要 JDK/Maven；`docker-compose.yml` 同时编排两个服务。

前置：Docker Desktop / Docker Engine（本机已验证 arm64）、宿主机 8886/8887 空闲。

```bash
# 仓库根目录
docker compose build          # 首次拉基础镜像并下载 Maven 依赖，耗时几分钟
docker compose up -d
docker compose ps             # 等待两个服务都 healthy
```

宿主访问：

- 客户端页面/API：<http://127.0.0.1:8887/>
- 服务端 AgentCard：<http://127.0.0.1:8886/.well-known/agent-card.json>

先验证发现链路（不消耗 LLM）：

```bash
curl -s http://127.0.0.1:8886/.well-known/agent-card.json | jq '{name,url,preferredTransport}'
curl -s http://127.0.0.1:8887/api/remote/card | jq '{name,url,preferredTransport}'
# 容器内互访（卡片 url 是 compose 服务名）
docker compose exec -T a2a-client-agent \
  curl -fsS http://a2a-server-agent:8886/.well-known/agent-card.json | jq -r .name
```

再发起真实调用（需要有效的 DashScope key，见下文）：

```bash
curl -s --max-time 150 -X POST http://127.0.0.1:8887/api/chat \
  -H 'Content-Type: application/json' \
  -d '{"message":"帮我查一下客户 C001 的订单到哪了"}' | jq .
```

### 容器内的地址覆盖

容器里不能沿用 yml 的 `127.0.0.1`，compose 已做如下覆盖：

| 变量 | 容器值 | 原因 |
|---|---|---|
| `SERVER_ADDRESS` | `0.0.0.0` | 默认 `127.0.0.1` 只监听回环，端口映射不可用 |
| `AGENTSCOPE_A2A_SERVER_CARD_URL` | `http://a2a-server-agent:8886` | 客户端按卡片 url 建 transport，不能用 127.0.0.1 |
| `A2A_SERVER_BASE_URL` | `http://a2a-server-agent:8886` | 客户端 well-known 拉卡片的地址 |
| `A2A_CLIENT_DISCOVERY_MODE` | `well-known` | Docker 默认关闭 Nacos，启动更确定 |

宿主仍通过 `127.0.0.1:8886/8887` 访问；容器之间走 compose 网络的服务名 DNS。
宿主端口可用 `A2A_SERVER_PORT` / `A2A_CLIENT_PORT` 覆盖（容器内端口固定）。

> 启动日志里的 `AgentCardValidator ... URL ... does not correspond ...` WARN 是容器部署的预期现象：
> 服务端绑定地址是 `0.0.0.0`，卡片对外地址是服务名；客户端按卡片 url 调用，不受影响。

### 密钥覆盖

`DASHSCOPE_API_KEY` 不再内置 fallback，必须通过环境变量注入，未设置时服务启动失败。
宿主机直接运行时先 export：

```bash
export DASHSCOPE_API_KEY=sk-xxx
```

Docker Compose 部署时：

```bash
cp .env.example .env
# 取消注释并填写 DASHSCOPE_API_KEY / NACOS_PASSWORD
docker compose up -d
```

> 密钥只在运行期注入，不要提交 `.env`，也不要把含密钥的镜像推到公共 registry。

### 可选：走 Nacos 发现

Docker 默认 `A2A_NACOS_ENABLED=false`。Nacos 3 里若已有旧的
`order-specialist@0.1.0` 卡片（url 指向 `127.0.0.1:8886`），同版本 release 可能被忽略，
需要先删旧卡片（或 bump `AGENTSCOPE_A2A_SERVER_CARD_VERSION`）：

```bash
TOKEN=$(curl -s -X POST http://127.0.0.1:8848/nacos/v3/auth/user/login \
  -d 'username=nacos' --data-urlencode "password=$NACOS_PASSWORD" | jq -r .accessToken)
curl -X DELETE "http://127.0.0.1:8848/nacos/v3/admin/ai/a2a?agentName=order-specialist&version=0.1.0&namespaceId=public&accessToken=$TOKEN"
```

再启动（Nacos 在宿主机 8848/9848，容器经 `host.docker.internal` 访问）：

```bash
A2A_NACOS_ENABLED=true A2A_CLIENT_DISCOVERY_MODE=nacos docker compose up -d
```

Nacos 模式下卡片 url 是 `http://a2a-server-agent:8886`，只在 compose 网络内可解析；
宿主机浏览器仍访问 `127.0.0.1:8887`。

### 停止

```bash
docker compose down
```
