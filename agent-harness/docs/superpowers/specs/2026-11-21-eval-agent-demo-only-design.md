# eval-agent 去除评测实现设计

**日期:** 2026-11-21
**状态:** 已确认执行

## 意图

当前阶段不做具体评测，只保留 Agent 运行、OTel 追踪（OTLP + 控制台）和聊天演示页。
把评测专用的 dataset / runner / metrics / report / 内存取数链路整体移除。

## 目标

- 删除 `eval/` 包下全部评测实现和对应 4 个测试。
- 删除 `EvalTraceMiddleware` 及其测试：它补的 `eval.*` 属性属于评测语义。
- 删除 `application-eval.yml`、`dataset.yaml`、`-Peval` profile、Jackson YAML/databind 依赖。
- `EvalProperties` 只保留 Agent 仍需的 `max-iters`、`sys-prompt`。
- `CredentialValidator` 去掉 eval profile 分支，缺 key 时统一 warn。
- 保留：Agent 配置、工具、聊天页、OTLP 导出、控制台 Span、`ChatController`。

## 非目标

- 不改模块名/artifact、不改 agent 名、不改 `gen_ai.*` 标准字段。
- 不新增会话关联中间件；删除 `EvalTraceMiddleware` 后 span 不再带 `eval.session.id` / `eval.tool.states` / `eval.kb.hit.count`。
- 不删除历史文档 `docs/superpowers/` 下的旧评测设计/计划。

## 保留后的链路

```text
AgentScope ReActAgent
  └─ OtelTracingMiddleware (内建)
       ├─ invoke_agent <agent>
       ├─ chat <model>
       └─ execute_tool <tools>
            ↓ OTel SDK (GlobalOpenTelemetry)
       ├─ BatchSpanProcessor → OtlpHttpSpanExporter → 127.0.0.1:4318 → ES
       └─ ConsoleSpanProcessor → 控制台紧凑摘要
```

## 验证

1. `mvn -pl eval-agent -am test` → 13/13（删除 14 项评测/中间件测试）。
2. web profile 启动，确认 OTLP/console 开启。
3. `curl POST /api/chat` 触发一次对话，控制台出现 `invoke_agent` / `chat` / `execute_tool` 三类 span。
4. 查询 ES 中最近的 `service.name=eval-agent` trace，确认 collector→ES 链路正常。
