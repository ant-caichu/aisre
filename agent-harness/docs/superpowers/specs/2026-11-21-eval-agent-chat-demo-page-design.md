# eval-agent 纯聊天演示页设计

**日期:** 2026-11-21
**状态:** 待确认

## 意图

给 eval-agent 加一个可以直接演示的聊天页面,调用 `ChatController.ask`(`POST /api/chat`),
用于向他人展示 agent 的回答效果,同时保留最简单的本地联调能力。

## 目标

- 新增一个静态页面,启动 eval-agent 后访问 `http://localhost:8885/` 即可使用。
- 单文件、零构建、无新增后端接口或依赖。
- 聊天记录、sessionId、发送中状态、错误提示完整,适合直接演示。
- 明确提示“服务无跨请求记忆,sessionId 仅用于 trace 归属”,避免误解为多轮记忆。

## 非目标

- 不做右侧会话/追踪面板,不查询 Kibana/Elasticsearch。
- 不做 SSE/流式输出:现有接口是普通 POST,返回一次性 `{sessionId, answer}`。
- 不做 markdown 渲染、文件上传、多会话管理。
- 不新增自动化 UI 测试工具(仓库没有浏览器测试链)。

## 方案

单文件静态页 `eval-agent/src/main/resources/static/index.html`,CSS/JS 内联。
Spring Boot WebFlux 默认把 `static/index.html` 映射到 `/`,无需 Controller 或配置。

否决的备选:
- 拆分 `app.js`/`app.css`:现有 react/skill/multi/plact 模块均为单文件,演示页无此必要。
- 引入 React/Vite:为一个纯静态演示页增加构建链,收益为零。
- 右侧追踪面板:用户已明确选择纯聊天页面。

## 页面结构

```text
┌ eval-agent · Chat Demo ───────────── session: web-ab12cd34  [新会话] ┐
│                                                                      │
│  🧑 按平台规则，C001 的订单到哪了？                                   │
│  🤖 正在思考…                                                         │
│  🤖 已发货，运单 SF123…，目前在派件                                    │
│                                                                      │
│  ┌──────────────────────────────────────────────────────────────┐    │
│  │ 输入问题…                                              [发送] │    │
│  └──────────────────────────────────────────────────────────────┘    │
│  本服务无跨请求记忆，sessionId 仅用于 trace 归属                      │
└──────────────────────────────────────────────────────────────────────┘
```

- 深色主题,沿用现有模块的 CSS 变量与等宽字体;单列居中,窄屏自适应。
- 输入框用 `textarea`,Enter 发送、Shift+Enter 换行;发送中按钮禁用并显示“思考中…”。
- 回答用 `textContent` + `white-space: pre-wrap` 渲染,避免把模型输出当 HTML。

## 行为

- `sessionId` 存在 `sessionStorage`,格式 `web-xxxxxxxx`(优先 `crypto.randomUUID`,不可用时回退随机串)。
- “新会话”:生成新 sessionId、清空聊天记录、聚焦输入框;不刷新页面。
- 发送:`POST /api/chat`,JSON `{sessionId, message}`;成功追加回答,失败显示 HTTP 状态与响应体,
  网络异常显示错误文本;无论成败都恢复输入状态。空消息不发送。
- 页面加载时聚焦输入框;聊天区自动滚到底部。

## 验证

1. `mvn -pl eval-agent spring-boot:run`(web profile)启动。
2. `curl -s http://localhost:8885/` 能返回页面 HTML。
3. 浏览器打开 `http://localhost:8885/`,发送示例问题,确认请求体、回答和 sessionId 展示正确。
4. 停掉 DashScope 网络或改错 key 后发送,确认错误提示可见且按钮恢复。
5. `mvn -pl eval-agent -am test` 仍为 23/23(本次不改 Java 代码,作为回归确认)。
