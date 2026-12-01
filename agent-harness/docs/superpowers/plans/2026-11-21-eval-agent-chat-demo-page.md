# eval-agent Chat Demo Page Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 新增一个单文件静态聊天页，调用 `POST /api/chat`，启动 eval-agent 后访问 `http://localhost:8885/` 即可演示。

**Architecture:** `src/main/resources/static/index.html` 由 Spring Boot WebFlux 直接映射到 `/`，不新增 Controller/配置。页面用内联 CSS/JS，`sessionStorage` 保存 sessionId，普通 `fetch` POST，回答用 `textContent` 渲染。一个 classpath 资源测试钉住端点、请求体和 XSS 安全渲染。

**Tech Stack:** 原生 HTML/CSS/JS；Spring Boot 4 WebFlux 静态资源；JUnit 5 + AssertJ（资源级回归测试）。

**Spec:** `docs/superpowers/specs/2026-11-21-eval-agent-chat-demo-page-design.md`

## Global Constraints

- 只新增 `static/index.html`（+ 一个资源测试），不改任何 Java 生产代码、pom 或配置。
- 页面必须引用 `POST /api/chat`，请求体 `{sessionId, message}`，响应 `{sessionId, answer}`。
- sessionId 存 `sessionStorage`，格式 `web-` + 8 位；初始无值时自动生成。
- 模型输出必须用 `textContent` 写入 DOM，不得用 `innerHTML`。
- 纯聊天布局：无右侧面板、无 Kibana/ES 查询、无示例问题按钮；示例只放在输入框 placeholder。
- 深色主题，沿用现有模块的色板与等宽字体；单列居中，窄屏自适应。
- 现有 23 项测试必须保持全绿。

## Review Focus

1. **空消息/纯空白**：不发起请求，输入框内容保留，不出现“思考中…”。（手动验证）
2. **非 2xx 响应**：错误气泡显示 HTTP 状态与响应体，输入框和按钮恢复。（手动验证）
3. **网络失败**：错误气泡显示异常文本，按钮恢复。（手动验证）
4. **模型输出含 HTML**：必须按纯文本显示，不能执行标签。（资源测试断言 `textContent`；逻辑审查）
5. **长回答/长会话**：聊天区滚动到底，气泡不溢出布局。（手动验证）
6. **Enter / Shift+Enter**：Enter 发送，Shift+Enter 换行，输入法组合期间不误发。（手动验证）
7. **新会话**：清空聊天、生成新 sessionId、更新 header、聚焦输入框。（资源测试断言 `id="new"`；手动验证）

---

### Task 1: 静态聊天页 + 资源测试

**Files:**
- Create: `eval-agent/src/main/resources/static/index.html`
- Test: `eval-agent/src/test/java/com/example/evalagent/web/ChatPageTest.java`

**Interfaces:**
- Consumes: `ChatController` 的 `POST /api/chat`，请求 `{"sessionId","message"}`，响应 `{"sessionId","answer"}`。
- Produces: 可直接访问的 `/` 页面；DOM 契约 `#chat`、`#q`、`#send`、`#sid`、`#new`、`#status`。

- [ ] **Step 1: 写失败测试 `ChatPageTest`**

```java
package com.example.evalagent.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;

class ChatPageTest {

    @Test
    void pageCallsChatEndpointAndRendersAnswersAsText() throws Exception {
        var resource = new ClassPathResource("static/index.html");
        String html = StreamUtils.copyToString(resource.getInputStream(), StandardCharsets.UTF_8);

        assertThat(html).contains("eval-agent · Chat Demo");
        assertThat(html).contains("fetch(\"/api/chat\"");
        assertThat(html).contains("JSON.stringify({ sessionId, message })");
        assertThat(html).contains("body.textContent = text");
        assertThat(html).doesNotContain("innerHTML");
        assertThat(html).contains("id=\"new\"");
        assertThat(html).contains("id=\"chat\"");
    }
}
```

- [ ] **Step 2: 运行测试，确认失败**

Run: `mvn -pl eval-agent -am test -Dtest=ChatPageTest`
Expected: FAIL（`static/index.html` 不存在，`Resource` 读取失败）。

- [ ] **Step 3: 创建 `static/index.html`**

实现设计文档中的纯聊天页面。必须包含：
- 顶部：`eval-agent · Chat Demo`、`session: web-xxxxxxxx`、`新会话` 按钮（`#new`）。
- 聊天区 `#chat`（`aria-live="polite"`），用户/Agent/错误三种气泡；回答 `white-space: pre-wrap`。
- 表单 `#f`：`textarea#q` + `button#send`；Enter 发送、Shift+Enter 换行、`isComposing` 时不发送。
- `fetch("/api/chat")`，JSON `{sessionId, message}`；成功读取 `{sessionId, answer}`，更新 header；失败显示 HTTP 状态 + 响应体；网络异常显示错误文本。
- 发送期间禁用输入与按钮，显示“思考中…”临时气泡；`finally` 恢复并聚焦。
- `#new`：重新生成 sessionId、清空聊天、清空输入、聚焦。
- 底部提示：“服务无跨请求记忆；sessionId 仅用于 trace 归属。”
- 不引入任何外部 JS/CSS/字体；不新增后端。

- [ ] **Step 4: 运行资源测试，确认通过**

Run: `mvn -pl eval-agent -am test -Dtest=ChatPageTest`
Expected: PASS（1 test）。

- [ ] **Step 5: 验证页面可被服务**

```bash
mvn -pl eval-agent -Peval spring-boot:run &   # 或另开终端，评测 profile 会跑 case；仅验证页面时用 web profile
# 更合适：mvn -pl eval-agent spring-boot:run
curl -s -o /tmp/chat-page.html -w '%{http_code}\n' http://localhost:8885/
# 期望 200，且 /tmp/chat-page.html 含 "eval-agent · Chat Demo" 与 'fetch("/api/chat"'
```

备注：`-Peval` 会启动 `EvaluationRunner` 跑 3 个 case；仅验证静态页时用默认 web profile，验证完停止进程。

- [ ] **Step 6: 跑全量测试**

Run: `mvn -pl eval-agent -am test`
Expected: BUILD SUCCESS；24/24（原 23 + ChatPageTest）。

- [ ] **Step 7: 提交**

```bash
git add eval-agent/src/main/resources/static/index.html \
        eval-agent/src/test/java/com/example/evalagent/web/ChatPageTest.java
git commit -m "feat(eval-agent): add chat demo page

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

## Self-Review

- Spec 覆盖：单文件静态页 ✓、纯聊天 ✓、sessionId/新会话 ✓、发送/错误/加载状态 ✓、XSS 安全 ✓、无后端改动 ✓。
- 测试：资源测试钉住端点、请求体、`textContent`、无 `innerHTML`、DOM 契约；浏览器交互项在 Review Focus 中列为手动验证（仓库无浏览器测试链）。
- 比例：一个 HTML 文件 + 一个资源测试；计划没有转录整页代码。
